# Dash 모듈 만들기

모듈은 하나의 JSON 파일입니다. 프로그램 코드는 없습니다. 준비된 단계를 조합하면 Dash가 실행합니다. 같은 파일이 Paper, NeoForge, Fabric에서 작동합니다.

1. Dash에서 **모듈** 페이지를 열고 예제 파일을 내려받으세요.
2. 아무 텍스트 편집기로나 수정하세요.
3. **내 모듈** 아래에 추가하세요. Dash가 파일을 검사하고 무엇이 어디에서 잘못되었는지 알려 줍니다.
4. **먼저 혼자 테스트** 버튼을 누르고 자신의 플레이어 이름을 입력하세요. 모듈은 본인에게만 보이고, 별도의 데이터를 사용하며, 콘솔 명령어는 로그에만 기록됩니다. 잘 작동하면 **모두에게 켜기** 버튼을 누르세요.

모듈을 변경하려면 새 파일을 다시 추가하세요. 설정과 데이터는 유지됩니다.

파일을 직접 작성할 필요는 없습니다. **고급 빌더**는 모든 모듈을 열어 선으로 이어진 카드(**Trails**)나 블록으로 보여 줍니다. **코드** 버튼을 누르면 파일을 볼 수 있습니다.

## 파일

| 키 | 의미 |
| --- | --- |
| `format` | 항상 `1`입니다. |
| `id` | 짧은 이름, 예: `lucky-coin`. a-z, 0-9, `-`만 사용합니다. 절대 바뀌지 않습니다. |
| `name`, `version`, `author`, `about` | Dash에 표시됩니다. |
| `icon` | Google Material Symbols의 이름, 예: `redeem`. |
| `category` | `Team`, `Teleport`, `Players`, `Server`, `Fun` 또는 `Other`. |
| `settings` | 관리자가 Dash에서 변경할 수 있는 항목. |
| `permissions` | 추가 권한: `{"id": "others", "label": "Use it for others", "who": "team"}`. |
| `commands`, `events`, `timers` | 어떤 일이 일어나는 시점. |
| `blocks` | 이름을 붙인 나만의 단계입니다. 아래를 참고하세요. |
| `lists` | 모듈 페이지에 표시되는 버튼이 있는 목록. |
| `texts`, `languages` | 플레이어용 텍스트와 번역. |
| `page` | 선택 사항: 직접 만든 HTML 페이지. |
| `share` | `true`: 관리자는 하나의 NeoDash에 연결된 모든 서버에서 `data.player` 값을 똑같이 유지할 수 있습니다. |

`"//"` 키에는 어디서나 주석을 쓸 수 있습니다.

## 설정

`{"id": "max", "type": "number", "label": "Homes per player", "help": "...", "default": 3, "min": 1, "max": 100}`

종류: `text`(색과 값이 있는 한 줄), `lines`(여러 줄), `number`, `toggle`, `choice`(`options` 및 `names` 사용), `word`, `words`(값이 없는 일반 글자), `commands`(콘솔 명령어, `run` 단계에서만), `table`(여러 행, `columns` 사용). `webhook`은(는) Discord 채널의 비밀 주소이며 `discord` 단계에서만 씁니다. `"pick": "items"`(또는 `item`, `sound`, `worlds`, `group`)을(를) 쓰면 관리자가 직접 입력하는 대신 그림이나 이름에서 고를 수 있습니다.

## 명령어, 이벤트, 타이머

```json
{ "name": "heal", "aliases": ["h"], "about": "Fill up all hearts", "who": "team", "cooldown": "60",
  "args": [{ "name": "target", "type": "player", "optional": true }],
  "do": [{ "heal": true, "for": "either(target, player)" }] }
```

* `who`: `everyone`, `team`(운영자) 또는 `nobody`. 관리자가 변경할 수 있습니다. 권한 플러그인은 `dash.module.<id>.<command>` 권한을 사용할 수 있습니다.
* `args` 종류: `word`, `number`, `player`, `account`(돈이 있는 플레이어, 접속 여부 무관), 그리고 뒤에 오는 모든 내용을 받는 `text`. `suggest` 값은 목록을 만드는 수식입니다.
* `console: true` 설정은 콘솔에서 명령어를 허용합니다. 이때 `player` 값은 비어 있습니다.
* `cooldown` 값은 초를 나타내는 수식입니다. `nowait` 권한이 있으면 기다리지 않습니다.

`{"on": "join", "do": [...]}`. 이벤트와 값:

| 이벤트 | 값 |
| --- | --- |
| `start`, `stop` | 모듈이 켜지거나 꺼질 때. |
| `join` | `event.first`. `message` 단계로 입장 메시지를 바꿉니다. |
| `quit`, `death` | 사망 시 `event.place`, `event.killer`, `event.text`. `message` 단계로 메시지를 바꿉니다. |
| `chat` | `event.message`. 모양은 `format`, 중지는 `cancel` 단계를 사용하세요. |
| `respawn` | `event.bed` |
| `teleport` | `event.from`, `event.to` |
| `bed`, `sneak` | `event.sneaking` |
| `break`, `place` | `event.block`, `event.place` |
| `click` | 우클릭: `event.block`, `event.item`, `event.place`. |
| `attack`, `talk`, `kill` | `event.type`, `event.name`, `event.place`, 상대가 플레이어였다면 `event.player`도. |
| `hurt` | `event.amount`, `event.cause`, `event.type`, `event.player` |
| `eat`, `craft`, `pickup`, `drop`, `fish` | `event.item`, `event.amount` |
| `advancement` | `event.title`, `event.id` |
| `typed` | 모든 명령어: `event.command`, `event.text`. 비밀번호는 절대 전달되지 않습니다. |
| `level`, `world` | `event.from`, `event.to` |
| `sprint`, `swim`, `glide` | `event.on` |
| `day`, `night` | 낮 또는 밤이 시작될 때. |
| `enter`, `leave` | `"area": "around(data.server.spot, 10)"`이(가) 필요합니다. |
| `signal` | `"name": "go"`이(가) 필요합니다. 값은 `event.value`입니다. |

`{"seconds": 10, "for": "players", "do": [...]}` 타이머는 플레이어마다 실행되고, `"for": "server"` 설정이면 한 번만 실행됩니다. `{"at": ["18:00"], "days": ["fri", "sat"], "do": [...]}` 타이머는 하루 중 정해진 시각에 실행됩니다.

`cancel` 단계는 `break`, `place`, `click`, `attack`, `talk`, `hurt`, `typed`도 멈춥니다. 모든 이벤트에 `"when": "formula"`을(를) 넣을 수 있습니다.

## 단계

모든 단계에 `"when": "formula"` 조건을 넣을 수 있습니다. 플레이어용 단계는 시작한 플레이어 또는 `"for": "formula"` 대상에게 적용됩니다.

| 단계 | 하는 일 |
| --- | --- |
| `{"tell": "text"}` | 플레이어에게 보내는 메시지. |
| `{"fail": "text"}` | 메시지를 보내고 끝냅니다. |
| `{"broadcast": "text", "node": "use"}` | 모두에게 또는 권한이 있는 사람에게만 보내는 메시지. |
| `{"if": "formula", "then": [...], "else": [...]}` | 조건 분기. |
| `{"each": "name", "in": "list", "do": [...]}` | 모든 값에 대해 반복합니다. |
| `{"repeat": "5", "as": "i", "do": [...]}`, `{"while": "formula", "do": [...]}` | 몇 번 반복하거나, 조건이 참인 동안 반복합니다. `break` 단계는 반복을 빠져나가고, `next` 단계는 다음 반복으로 넘어갑니다. |
| `{"later": "10", "do": [...]}` | 기다리지 않고 나중에 어떤 일을 합니다. |
| `{"send": "go", "with": "5"}` | 모듈에 있는 이 이름의 `signal` 이벤트를 모두 시작합니다. |
| `{"call": "name", "with": {"who": "player"}, "into": "result"}` | 나만의 블록을 실행합니다. `answer` 단계는 값을 돌려줍니다: `{"answer": "5"}`. |
| `{"let": "name", "be": "formula"}` | 이번 실행 동안 값을 기억합니다. |
| `{"set": "data.player.points", "to": "5"}` | 값을 저장합니다. `add`(`by` 사용) 단계는 더하고, `remove` 단계는 삭제합니다. |
| `{"wait": "3"}`, `{"stop": true}` | 몇 초 기다리거나 여기서 끝냅니다. |
| `{"command": "give {player.name} bread"}` | 콘솔 명령어. 첫 단어는 고정입니다. `op` 또는 `stop` 같은 명령어는 허용되지 않습니다. |
| `{"run": "settings.commands"}` | 설정에 있는 콘솔 명령어. |
| `{"teleport": "place", "who": "player", "warmup": "3", "warmupText": "...", "movedText": "..."}` | 장소나 플레이어에게 순간이동합니다. |
| `{"spread": "5000", "min": "500", "world": "'world'"}` | 무작위의 안전한 장소로 순간이동합니다. |
| `heal`, `feed`, `fly`, `god`, `freeze`, `vanish` | 수식으로 켜거나 끕니다: `{"fly": "true"}`. |
| `{"speed": "3"}`, `{"mode": "adventure"}` | 1부터 10까지의 속도, 게임 모드. |
| `{"give": "'diamond_sword 1 sharpness:2 name:My_Sword'"}` | 아이템 하나 또는 목록. |
| `{"effect": "minecraft:speed", "seconds": "30", "level": "2"}` | 물약 효과. |
| `{"title": "text", "subtitle": "text", "seconds": "3"}`, `{"actionbar": "text"}` | 화면에 표시되는 텍스트. |
| `{"sound": "entity.player.levelup", "volume": "1", "pitch": "1"}` | 소리. |
| `{"bossbar": "text", "color": "red", "progress": "50"}`, `{"bossbar": false}` | 화면 위 막대. |
| `{"particle": "heart", "at": "player.place", "count": "10", "spread": "0.5", "motion": "0"}` | 입자. |
| `{"sidebar": "title", "lines": "settings.lines", "animation": "wave"}`, `{"sidebar": false}` | 오른쪽의 사이드바입니다. 제목을 움직일 수 있습니다: `wave`, `rainbow`, `blink` 또는 `type`. |
| `{"tablist": "text above", "footer": "text below"}`, `{"tabname": "text"}` | 플레이어 목록. |
| `{"nametag": "&6[VIP] ", "suffix": "text", "order": "10"}`, `{"nametag": false}` | 머리 위와 플레이어 목록에서 이름 앞뒤에 붙는 글자입니다. `order` 값이 작을수록 목록에서 위에 나옵니다. |
| `{"nick": "&dFoxy"}`, `{"nick": false}` | 다른 사람들에게 플레이어를 다른 이름으로 보여 줍니다. |
| `{"skin": "Notch", "else": [...]}`, `{"skin": false}` | Minecraft 계정의 스킨 또는 `value` 및 `signature`(으)로 지정한 스킨입니다. 해당 계정이 없으면 `else`이(가) 실행됩니다. |
| `{"rank": "vip", "days": "30"}`, `{"unrank": "vip"}` | **Ranks** 모듈의 랭크를 주거나 뺍니다. 플레이어는 자신보다 낮은 랭크만 줄 수 있습니다. |
| `{"dash": "maintenance on"}` | Dash에서 하는 작업: `maintenance`, `restart`, `backup`, `announce`, `switch`, `kick` 또는 `ticket`. 플레이어에게는 해당 권한이 있는 연결된 Dash 계정이 필요합니다. |
| `{"open": "workbench"}` | `enderchest`, `trash` 값도 가능합니다. |
| `{"menu": "title", "items": [{"item": "'diamond'", "name": "text", "lore": "text", "do": [...]}]}` | 클릭할 수 있는 메뉴입니다. 버튼에는 `"each": "row", "in": "settings.goods"`(항목마다 버튼 하나), `"slot": "5"`, `"when"`, `"close": true` 값도 넣을 수 있습니다. `click` 값은 왼쪽, 오른쪽 또는 Shift 클릭입니다. |
| `{"earn": "100"}`, `{"charge": "50", "else": [...]}` | 돈입니다. 돈이 부족하면 `else` 단계가 실행되고 실행이 끝납니다. |
| `{"take": "'diamond 3'", "else": [...]}` | 같은 방식으로 아이템을 가져갑니다. |
| `{"perform": "spawn"}` | 플레이어가 자신의 권한으로 명령어를 실행합니다. |
| `{"health": "20"}`, `{"food": "20"}`, `{"levels": "5"}`, `{"xp": "50"}` | 하트, 허기, 레벨을 정하고 경험치를 줍니다. |
| `{"hurt": "4"}`, `{"burn": "3"}`, `{"push": "1", "forward": "0.5"}` | 피해 주기, 몇 초 동안 불태우기, 위나 앞으로 날리기. |
| `{"equip": "'iron_helmet'", "slot": "'head'"}`, `{"clearitems": true}` | 아이템 착용시키기, 인벤토리 비우기. |
| `{"respawnpoint": "player.place"}` | 플레이어가 리스폰하는 곳. |
| `{"block": "stone", "at": "place"}`, `{"fill": "glass", "from": "place", "to": "place"}` | 블록을 바꿉니다. 한 번에 최대 20,000개. |
| `{"summon": "zombie", "at": "place", "count": "3", "name": "text"}`, `{"drop": "'diamond 3'", "at": "place"}` | 생물 만들기, 아이템 떨어뜨리기. |
| `{"explode": "2", "at": "place", "breaks": "false"}`, `{"lightning": "place", "harm": "false"}` | 폭발과 번개. |
| `{"weather": "rain"}`, `{"clock": "18:00"}` | 날씨(맑음, 비, 뇌우)와 게임의 시간. |
| `{"discord": "text", "to": "settings.channel", "name": "text"}` | Discord 채널에 보내는 메시지. |
| `{"kick": "text"}`, `{"skipnight": true}`, `{"log": "text"}` | 추방, 밤 건너뛰기, 모듈 로그에 기록. |

## 텍스트와 수식

글자에는 색(`&a`, `&#ff8800`), 값(`{player.name}`), 링크(`[[Click me|/spawn]]`)를 넣을 수 있습니다. 중괄호는 `{{`(으)로 쓰세요. 플레이어가 입력한 내용은 항상 일반 글자로 들어갑니다. `{?player.op}`(으)로 시작하는 글자나 줄은 이 수식이 참인 동안에만 표시됩니다.

수식에서 쓸 수 있는 기호: `+ - * / %`, `== != < <= > >=`, `&& || !`, `a ? b : c`, `'text'`, `[lists]`, `a.b`, `a[b]`.

| 이름 | 내용 |
| --- | --- |
| `player` | `name id world x y z place health maxhealth food level ping mode op flying canfly sneaking sleeping vanished frozen god idle playtime kills deaths money balance biome item itemname itemamount offhand below target targetplace sprinting swimming gliding burning wet ground riding exp freeslots mobkills rank rankid ranks rankplace prefix suffix role team teamtag nick nickname realname` |
| `settings`, `texts` | 내 설정과 텍스트. |
| `data.player`, `data.server`, `data.all` | 저장된 값: 플레이어, 서버, 모든 사람(`id`, `name`, `data` 값이 있는 행). |
| `session.player`, `session.server` | 플레이어가 나가거나 모듈이 멈출 때까지 유지되는 값. |
| `server` | `online max tps world worlds time night weather bank` |

함수: `count has keys values entries first last join split where sort top nested pick plus lower upper trim contains starts ends replace slice round floor min max abs number text random time now date either id distance place color plain online player can dataof sessionof inventory money price richest command known ranks hasrank mayrank`

숫자와 텍스트: `ceil sqrt power sin cos sum average commas short bar times title isnumber`. 목록: `range reverse shuffle unique without find part map luck`. 장소: `offset ahead center area around inside block biome surface mobs near`. 아이템: `carries`.

예: `where(online(), 'sleeping')`, `can(player, 'others')`, `dataof(target).points`, `time(90)` 결과는 `1m 30s`, `top(data.all, 'data.points', 10)`, `inside(player, around(data.server.spot, 20))`, `luck(settings.prizes, 'luck')`.

## 나만의 블록

```json
"blocks": [{ "name": "reward", "args": ["who", "amount"], "do": [
  { "earn": "amount", "for": "who" },
  { "answer": "who.money" }] }]
```

`{"call": "reward", "with": {"who": "player", "amount": "10"}}`(으)로 사용합니다. 안에서 기억한 값은 안에서만 유지됩니다.

## 나만의 페이지

`page` 값은 자체 디자인을 가진 완전한 HTML 페이지입니다. 닫힌 프레임에서 실행되므로 Dash 접근, 쿠키, 네트워크를 사용할 수 없습니다. `dashModule` 객체에는 `name`, `version`, `state`, `settings`, `data`(`data.server` 안의 값)이 들어 있습니다.

## 제한

한 번의 실행은 10,000단계 또는 100ms 후에 끝납니다(대기 시간은 제외). 1분 안에 오류가 20번 발생하면 Dash가 모듈을 끄고 이유를 표시합니다.
