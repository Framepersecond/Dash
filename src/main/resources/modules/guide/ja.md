# Dashモジュールの作り方

モジュールは1つのJSONファイルです。プログラムコードは含みません。用意されたステップを組み合わせると、Dashが実行します。同じファイルがPaper、NeoForge、Fabricで動きます。

1. Dashで**モジュール**を開き、サンプルファイルをダウンロードします。
2. 好きなテキストエディターで変更します。
3. **自分のモジュール**に追加します。Dashがファイルを確認し、どこに何の問題があるかを知らせます。
4. **まず一人で試す**を押して、自分のプレイヤー名を入力します。モジュールに気づくのは自分だけで、データは別に保存され、コンソールコマンドはログに書かれるだけです。うまく動いたら**全員向けにオンにする**を押します。

モジュールを変更するには、新しいファイルをもう一度追加します。設定とデータは残ります。

ファイルを自分で書く必要はありません。**上級ビルダー**はどのモジュールも開いて、線でつながったカード（**Trails**）またはブロックとして表示します。**コード**ボタンでファイルを確認できます。

## ファイル

| キー | 意味 |
| --- | --- |
| `format` | 常に`1`。 |
| `id` | 短い名前。例: `lucky-coin`。a-z、0-9、`-`が使えます。後から変わることはありません。 |
| `name`, `version`, `author`, `about` | Dashに表示されます。 |
| `icon` | GoogleのMaterial Symbolsの名前。例: `redeem`。 |
| `category` | `Team`、`Teleport`、`Players`、`Server`、`Fun`、`Other`のいずれか。 |
| `settings` | 管理者がDashで変更できる項目。 |
| `permissions` | 追加の権限: `{"id": "others", "label": "Use it for others", "who": "team"}`。 |
| `commands`, `events`, `timers` | 何かが起こるタイミング。 |
| `blocks` | 名前を付けた自分だけの手順です。下を参照してください。 |
| `lists` | モジュールのページに表示する、ボタン付きのリスト。 |
| `texts`, `languages` | プレイヤー向けのテキストとその翻訳。 |
| `page` | 任意: 独自のHTMLページ。 |
| `share` | `true`: 管理者は、1つのNeoDashにあるすべてのサーバーで`data.player`を共通にできます。 |

キー`"//"`には、どこにでもコメントを書けます。

## 設定

`{"id": "max", "type": "number", "label": "Homes per player", "help": "...", "default": 3, "min": 1, "max": 100}`

種類: `text`（色と値を使える1行）、`lines`（複数行）、`number`、`toggle`、`choice`（`options`と`names`を指定可）、`word`、`words`（値を使わない普通のテキスト）、`commands`（コンソールコマンド。ステップ`run`専用）、`table`（行の一覧。`columns`を指定）。`webhook`はDiscordチャンネルの秘密のアドレスで、ステップ`discord`専用です。`"pick": "items"`（または`item`、`sound`、`worlds`、`group`）を使うと、管理者は入力する代わりに画像や名前から選べます。

## コマンド、イベント、タイマー

```json
{ "name": "heal", "aliases": ["h"], "about": "Fill up all hearts", "who": "team", "cooldown": "60",
  "args": [{ "name": "target", "type": "player", "optional": true }],
  "do": [{ "heal": true, "for": "either(target, player)" }] }
```

* `who`: `everyone`、`team`（オペレーター）、`nobody`。管理者が変更できます。権限プラグインでは`dash.module.<id>.<command>`を使えます。
* `args`の種類: `word`、`number`、`player`、`account`（オンラインかどうかを問わず、お金を持つプレイヤー）、および残りすべてを受け取る`text`。`suggest`はリストを返す式です。
* `console: true`でコンソールからのコマンドを許可します。その場合、`player`は空です。
* `cooldown`は秒数を返す式です。権限`nowait`があると待ち時間がなくなります。

`{"on": "join", "do": [...]}`。イベントとその値:

| イベント | 値 |
| --- | --- |
| `start`, `stop` | モジュールがオンまたはオフになったとき。 |
| `join` | `event.first`。ステップ`message`で参加メッセージを変更します。 |
| `quit`, `death` | 死亡時は`event.place`、`event.killer`、`event.text`。`message`でメッセージを変更します。 |
| `chat` | `event.message`。見た目は`format`で変え、`cancel`で止めます。 |
| `respawn` | `event.bed` |
| `teleport` | `event.from`, `event.to` |
| `bed`, `sneak` | `event.sneaking` |
| `break`, `place` | `event.block`, `event.place` |
| `click` | 右クリック: `event.block`、`event.item`、`event.place`。 |
| `attack`, `talk`, `kill` | `event.type`、`event.name`、`event.place`。相手がプレイヤーの場合は`event.player`も。 |
| `hurt` | `event.amount`, `event.cause`, `event.type`, `event.player` |
| `eat`, `craft`, `pickup`, `drop`, `fish` | `event.item`, `event.amount` |
| `advancement` | `event.title`, `event.id` |
| `typed` | すべてのコマンド: `event.command`、`event.text`。パスワードが渡されることはありません。 |
| `level`, `world` | `event.from`, `event.to` |
| `sprint`, `swim`, `glide` | `event.on` |
| `day`, `night` | 昼または夜が始まるとき。 |
| `enter`, `leave` | `"area": "around(data.server.spot, 10)"`が必要です。 |
| `signal` | `"name": "go"`が必要です。値は`event.value`です。 |

`{"seconds": 10, "for": "players", "do": [...]}`はプレイヤーごとに実行され、`"for": "server"`を付けると1回だけ実行されます。`{"at": ["18:00"], "days": ["fri", "sat"], "do": [...]}`は決まった時刻に実行されます。

ステップ`cancel`は、`break`、`place`、`click`、`attack`、`talk`、`hurt`、`typed`も止めます。どのイベントにも`"when": "formula"`を付けられます。

## ステップ

どのステップにも`"when": "formula"`を付けられます。プレイヤー向けのステップは、開始したプレイヤーか`"for": "formula"`で指定した相手に作用します。

| ステップ | 動作 |
| --- | --- |
| `{"tell": "text"}` | プレイヤーへのメッセージ。 |
| `{"fail": "text"}` | メッセージを出して終了します。 |
| `{"broadcast": "text", "node": "use"}` | 全員、または権限を持つ人だけへのメッセージ。 |
| `{"if": "formula", "then": [...], "else": [...]}` | 条件分岐。 |
| `{"each": "name", "in": "list", "do": [...]}` | すべての値について繰り返します。 |
| `{"repeat": "5", "as": "i", "do": [...]}`, `{"while": "formula", "do": [...]}` | 何回か、または条件が正しい間繰り返します。`break`でループを抜け、`next`で次の回に進みます。 |
| `{"later": "10", "do": [...]}` | 待たずに、あとで何かを実行します。 |
| `{"send": "go", "with": "5"}` | モジュール内の、この名前の`signal`イベントをすべて開始します。 |
| `{"call": "name", "with": {"who": "player"}, "into": "result"}` | 自分のブロックを実行します。`answer`で値を返します: `{"answer": "5"}`。 |
| `{"let": "name", "be": "formula"}` | この実行の間だけ値を覚えます。 |
| `{"set": "data.player.points", "to": "5"}` | 値を保存します。`add`（`by`と併用）で加算、`remove`で削除します。 |
| `{"wait": "3"}`, `{"stop": true}` | 数秒待つか、ここで終了します。 |
| `{"command": "give {player.name} bread"}` | コンソールコマンド。最初の単語は固定です。`op`や`stop`などのコマンドは使えません。 |
| `{"run": "settings.commands"}` | 設定にあるコンソールコマンド。 |
| `{"teleport": "place", "who": "player", "warmup": "3", "warmupText": "...", "movedText": "..."}` | 場所またはプレイヤーへテレポートします。 |
| `{"spread": "5000", "min": "500", "world": "'world'"}` | ランダムな安全な場所へテレポートします。 |
| `heal`, `feed`, `fly`, `god`, `freeze`, `vanish` | 式でオンまたはオフにします: `{"fly": "true"}`。 |
| `{"speed": "3"}`, `{"mode": "adventure"}` | 1から10の速度、ゲームモード。 |
| `{"give": "'diamond_sword 1 sharpness:2 name:My_Sword'"}` | アイテム1つ、またはリスト。 |
| `{"effect": "minecraft:speed", "seconds": "30", "level": "2"}` | ポーション効果。 |
| `{"title": "text", "subtitle": "text", "seconds": "3"}`, `{"actionbar": "text"}` | 画面上のテキスト。 |
| `{"sound": "entity.player.levelup", "volume": "1", "pitch": "1"}` | サウンド。 |
| `{"bossbar": "text", "color": "red", "progress": "50"}`, `{"bossbar": false}` | 画面上部のバー。 |
| `{"particle": "heart", "at": "player.place", "count": "10", "spread": "0.5", "motion": "0"}` | パーティクル。 |
| `{"sidebar": "title", "lines": "settings.lines", "animation": "wave"}`, `{"sidebar": false}` | 右側のボードです。タイトルは動かせます: `wave`、`rainbow`、`blink`、`type`。 |
| `{"tablist": "text above", "footer": "text below"}`, `{"tabname": "text"}` | プレイヤーリスト。 |
| `{"nametag": "&6[VIP] ", "suffix": "text", "order": "10"}`, `{"nametag": false}` | 頭の上とプレイヤーリストで、名前の前後に付くテキストです。`order`が小さいほど、リストの上に表示されます。 |
| `{"nick": "&dFoxy"}`, `{"nick": false}` | ほかの人に、プレイヤーを別の名前で表示します。 |
| `{"skin": "Notch", "else": [...]}`, `{"skin": false}` | Minecraftアカウントのスキン、または`value`と`signature`で指定する独自のスキンです。そのアカウントがない場合は`else`が実行されます。 |
| `{"rank": "vip", "days": "30"}`, `{"unrank": "vip"}` | **Ranks**モジュールのランクを付けたり外したりします。プレイヤーが付けられるのは、自分より下のランクだけです。 |
| `{"dash": "maintenance on"}` | Dashでの操作: `maintenance`、`restart`、`backup`、`announce`、`switch`、`kick`、`ticket`。プレイヤーには、その権限があるリンク済みのDashアカウントが必要です。 |
| `{"open": "workbench"}` | `enderchest`と`trash`も使えます。 |
| `{"menu": "title", "items": [{"item": "'diamond'", "name": "text", "lore": "text", "do": [...]}]}` | クリックできるメニューです。ボタンには`"each": "row", "in": "settings.goods"`（項目ごとに1つのボタン）、`"slot": "5"`、`"when"`、`"close": true`も指定できます。`click`はleft、right、shiftのいずれかです。 |
| `{"earn": "100"}`, `{"charge": "50", "else": [...]}` | お金です。足りない場合は`else`が実行され、処理が終了します。 |
| `{"take": "'diamond 3'", "else": [...]}` | 同じ方法でアイテムを回収します。 |
| `{"perform": "spawn"}` | プレイヤーが自分の権限でコマンドを実行します。 |
| `{"health": "20"}`, `{"food": "20"}`, `{"levels": "5"}`, `{"xp": "50"}` | ハート、満腹度、レベルを設定し、経験値を与えます。 |
| `{"hurt": "4"}`, `{"burn": "3"}`, `{"push": "1", "forward": "0.5"}` | ダメージ、数秒間の炎上、上や前への吹き飛ばし。 |
| `{"equip": "'iron_helmet'", "slot": "'head'"}`, `{"clearitems": true}` | アイテムを装備させる、インベントリを空にする。 |
| `{"respawnpoint": "player.place"}` | プレイヤーがリスポーンする場所。 |
| `{"block": "stone", "at": "place"}`, `{"fill": "glass", "from": "place", "to": "place"}` | ブロックを変更します（一度に最大20,000個）。 |
| `{"summon": "zombie", "at": "place", "count": "3", "name": "text"}`, `{"drop": "'diamond 3'", "at": "place"}` | 生き物を出し、アイテムを落とします。 |
| `{"explode": "2", "at": "place", "breaks": "false"}`, `{"lightning": "place", "harm": "false"}` | 爆発と雷。 |
| `{"weather": "rain"}`, `{"clock": "18:00"}` | 天気（晴れ、雨、雷雨）とゲーム内の時刻。 |
| `{"discord": "text", "to": "settings.channel", "name": "text"}` | Discordチャンネルへのメッセージ。 |
| `{"kick": "text"}`, `{"skipnight": true}`, `{"log": "text"}` | キック、夜のスキップ、モジュールのログへの書き込み。 |

## テキストと式

テキストには色（`&a`、`&#ff8800`）、値（`{player.name}`）、リンク（`[[Click me|/spawn]]`）を使えます。波かっこは`{{`と書きます。プレイヤーが入力した内容は、常に普通のテキストとして挿入されます。`{?player.op}`で始まるテキストや行は、その式が正しい間だけ表示されます。

式では`+ - * / %`、`== != < <= > >=`、`&& || !`、`a ? b : c`、`'text'`、`[lists]`、`a.b`、`a[b]`を使えます。

| 名前 | 内容 |
| --- | --- |
| `player` | `name id world x y z place health maxhealth food level ping mode op flying canfly sneaking sleeping vanished frozen god idle playtime kills deaths money balance biome item itemname itemamount offhand below target targetplace sprinting swimming gliding burning wet ground riding exp freeslots mobkills rank rankid ranks rankplace prefix suffix role team teamtag nick nickname realname` |
| `settings`, `texts` | 自分の設定とテキスト。 |
| `data.player`, `data.server`, `data.all` | 保存された値: プレイヤー、サーバー、全員（`id`、`name`、`data`を持つ行）。 |
| `session.player`, `session.server` | プレイヤーが退出するかモジュールが止まるまでの値。 |
| `server` | `online max tps world worlds time night weather bank` |

関数: `count has keys values entries first last join split where sort top nested pick plus lower upper trim contains starts ends replace slice round floor min max abs number text random time now date either id distance place color plain online player can dataof sessionof inventory money price richest command known ranks hasrank mayrank`

数とテキスト: `ceil sqrt power sin cos sum average commas short bar times title isnumber`。リスト: `range reverse shuffle unique without find part map luck`。場所: `offset ahead center area around inside block biome surface mobs near`。アイテム: `carries`。

例: `where(online(), 'sleeping')`、`can(player, 'others')`、`dataof(target).points`、`time(90)`の結果は`1m 30s`、`top(data.all, 'data.points', 10)`、`inside(player, around(data.server.spot, 20))`、`luck(settings.prizes, 'luck')`。

## 自分のブロック

```json
"blocks": [{ "name": "reward", "args": ["who", "amount"], "do": [
  { "earn": "amount", "for": "who" },
  { "answer": "who.money" }] }]
```

`{"call": "reward", "with": {"who": "player", "amount": "10"}}`で使います。中で覚えた値は、中だけで有効です。

## 独自のページ

`page`は独自の見た目を持つ完全なHTMLページです。閉じたフレームの中で動き、Dashへのアクセス、Cookie、ネットワークは使えません。オブジェクト`dashModule`には`name`、`version`、`state`、`settings`、`data`（`data.server`の値）が入っています。

## 制限

1回の実行は10,000ステップまたは100ミリ秒で終わります（待ち時間は含みません）。1分間に20回エラーが起きると、Dashはモジュールをオフにして理由を表示します。
