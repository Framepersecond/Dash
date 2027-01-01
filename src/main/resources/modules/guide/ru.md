# Создание модулей Dash

Модуль — это один файл JSON. В нём нет программного кода: вы собираете готовые шаги, а Dash их выполняет. Один и тот же файл работает на Paper, NeoForge и Fabric.

1. В Dash откройте **Модули** и скачайте файл-пример.
2. Измените его в любом текстовом редакторе.
3. Добавьте его в разделе **Ваши модули**. Dash проверит файл и покажет, что не так и где.
4. Нажмите **Сначала попробовать в одиночку** и введите своё имя игрока. Модуль заметите только вы, он использует отдельные данные, а консольные команды только записываются в журнал. Когда всё работает, нажмите **Включить для всех**.

Чтобы изменить модуль, добавьте новый файл ещё раз. Настройки и данные сохранятся.

Вам не нужно писать файл самим: **расширенный конструктор** открывает любой модуль и показывает его в виде карточек с линиями (**Trails**) или блоков. Его кнопка **Код** показывает файл.

## Файл

| Ключ | Значение |
| --- | --- |
| `format` | Всегда `1`. |
| `id` | Короткое имя, например `lucky-coin`: a-z, 0-9 и `-`. Оно никогда не меняется. |
| `name`, `version`, `author`, `about` | Показывается в Dash. |
| `icon` | Название из Material Symbols от Google, например `redeem`. |
| `category` | `Team`, `Teleport`, `Players`, `Server`, `Fun` или `Other`. |
| `settings` | Что администраторы могут менять в Dash. |
| `permissions` | Дополнительные права: `{"id": "others", "label": "Use it for others", "who": "team"}`. |
| `commands`, `events`, `timers` | Когда что-то происходит. |
| `blocks` | Ваши собственные шаги с названием, смотрите ниже. |
| `lists` | Списки на странице модуля, с кнопками. |
| `texts`, `languages` | Тексты для игроков и их переводы. |
| `page` | Необязательно: ваша собственная HTML-страница. |
| `share` | `true`: администраторы могут сделать `data.player` одинаковыми на всех серверах одного NeoDash. |

Ключ `"//"` может содержать комментарий в любом месте.

## Настройки

`{"id": "max", "type": "number", "label": "Homes per player", "help": "...", "default": 3, "min": 1, "max": 100}`

Типы: `text` (одна строка с цветами и значениями), `lines` (несколько), `number`, `toggle`, `choice` (с `options` и `names`), `word`, `words` (простой текст без значений), `commands` (консольные команды, только для шага `run`) и `table` (строки таблицы, с `columns`). `webhook` — секретный адрес канала Discord, только для шага `discord`. `"pick": "items"` (или `item`, `sound`, `worlds`, `group`) позволяет админам выбирать из картинок или названий, а не вводить вручную.

## Команды, события и таймеры

```json
{ "name": "heal", "aliases": ["h"], "about": "Fill up all hearts", "who": "team", "cooldown": "60",
  "args": [{ "name": "target", "type": "player", "optional": true }],
  "do": [{ "heal": true, "for": "either(target, player)" }] }
```

* `who`: `everyone`, `team` (операторы) или `nobody`. Администраторы могут это изменить. Плагины прав могут использовать `dash.module.<id>.<command>`.
* Типы `args`: `word`, `number`, `player`, `account` (игрок с деньгами, в сети или нет) и `text` для всего, что идёт дальше. `suggest` — это формула со списком.
* `console: true` разрешает команду в консоли. Там `player` пусто.
* `cooldown` — это формула с секундами. Право `nowait` отменяет ожидание.

`{"on": "join", "do": [...]}`. События и их значения:

| Событие | Значения |
| --- | --- |
| `start`, `stop` | Модуль включается или выключается. |
| `join` | `event.first`. Шаг `message` меняет сообщение о входе. |
| `quit`, `death` | `event.place`, `event.killer` и `event.text` при смерти. `message` меняет сообщение. |
| `chat` | `event.message`. Используйте `format` для оформления или `cancel`, чтобы остановить его. |
| `respawn` | `event.bed` |
| `teleport` | `event.from`, `event.to` |
| `bed`, `sneak` | `event.sneaking` |
| `break`, `place` | `event.block`, `event.place` |
| `click` | Щелчок правой кнопкой: `event.block`, `event.item`, `event.place`. |
| `attack`, `talk`, `kill` | `event.type`, `event.name`, `event.place` и `event.player`, если это был игрок. |
| `hurt` | `event.amount`, `event.cause`, `event.type`, `event.player` |
| `eat`, `craft`, `pickup`, `drop`, `fish` | `event.item`, `event.amount` |
| `advancement` | `event.title`, `event.id` |
| `typed` | Любая команда: `event.command`, `event.text`. Пароли никогда не передаются. |
| `level`, `world` | `event.from`, `event.to` |
| `sprint`, `swim`, `glide` | `event.on` |
| `day`, `night` | Начинается день или ночь. |
| `enter`, `leave` | Нужно `"area": "around(data.server.spot, 10)"`. |
| `signal` | Нужно `"name": "go"`. Значение — `event.value`. |

`{"seconds": 10, "for": "players", "do": [...]}` выполняется для каждого игрока, а с `"for": "server"` — один раз. `{"at": ["18:00"], "days": ["fri", "sat"], "do": [...]}` выполняется в определённое время суток.

Шаг `cancel` также останавливает `break`, `place`, `click`, `attack`, `talk`, `hurt` и `typed`. У каждого события может быть `"when": "formula"`.

## Шаги

У каждого шага может быть `"when": "formula"`. Шаги для игроков действуют на игрока, который их запустил, или на `"for": "formula"`.

| Шаг | Что он делает |
| --- | --- |
| `{"tell": "text"}` | Сообщение игроку. |
| `{"fail": "text"}` | Сообщение, затем конец. |
| `{"broadcast": "text", "node": "use"}` | Сообщение всем или только тем, у кого есть право. |
| `{"if": "formula", "then": [...], "else": [...]}` | Условие. |
| `{"each": "name", "in": "list", "do": [...]}` | Повторить для каждого значения. |
| `{"repeat": "5", "as": "i", "do": [...]}`, `{"while": "formula", "do": [...]}` | Повторяет несколько раз или пока что-то верно. `break` выходит из цикла, `next` переходит к следующему кругу. |
| `{"later": "10", "do": [...]}` | Делает что-то позже, не дожидаясь этого. |
| `{"send": "go", "with": "5"}` | Запускает все события `signal` с этим названием в модуле. |
| `{"call": "name", "with": {"who": "player"}, "into": "result"}` | Выполняет ваш собственный блок. `answer` возвращает значение: `{"answer": "5"}`. |
| `{"let": "name", "be": "formula"}` | Запомнить значение на время этого запуска. |
| `{"set": "data.player.points", "to": "5"}` | Сохранить значение. `add` (с `by`) прибавляет, `remove` удаляет. |
| `{"wait": "3"}`, `{"stop": true}` | Подождать несколько секунд или закончить здесь. |
| `{"command": "give {player.name} bread"}` | Консольная команда. Первое слово фиксировано; такие команды, как `op` или `stop`, запрещены. |
| `{"run": "settings.commands"}` | Консольные команды из настройки. |
| `{"teleport": "place", "who": "player", "warmup": "3", "warmupText": "...", "movedText": "..."}` | Телепортация к месту или игроку. |
| `{"spread": "5000", "min": "500", "world": "'world'"}` | Телепортация в случайное безопасное место. |
| `heal`, `feed`, `fly`, `god`, `freeze`, `vanish` | Включить или выключить по формуле: `{"fly": "true"}`. |
| `{"speed": "3"}`, `{"mode": "adventure"}` | Скорость от 1 до 10, режим игры. |
| `{"give": "'diamond_sword 1 sharpness:2 name:My_Sword'"}` | Один предмет или список. |
| `{"effect": "minecraft:speed", "seconds": "30", "level": "2"}` | Эффект зелья. |
| `{"title": "text", "subtitle": "text", "seconds": "3"}`, `{"actionbar": "text"}` | Текст на экране. |
| `{"sound": "entity.player.levelup", "volume": "1", "pitch": "1"}` | Звук. |
| `{"bossbar": "text", "color": "red", "progress": "50"}`, `{"bossbar": false}` | Полоса сверху. |
| `{"particle": "heart", "at": "player.place", "count": "10", "spread": "0.5", "motion": "0"}` | Частицы. |
| `{"sidebar": "title", "lines": "settings.lines", "animation": "wave"}`, `{"sidebar": false}` | Панель справа. Заголовок может двигаться: `wave`, `rainbow`, `blink` или `type`. |
| `{"tablist": "text above", "footer": "text below"}`, `{"tabname": "text"}` | Список игроков. |
| `{"nametag": "&6[VIP] ", "suffix": "text", "order": "10"}`, `{"nametag": false}` | Текст вокруг имени, над головой и в списке игроков. Чем меньше `order`, тем выше в списке. |
| `{"nick": "&dFoxy"}`, `{"nick": false}` | Показывает игрока другим под другим именем. |
| `{"skin": "Notch", "else": [...]}`, `{"skin": false}` | Скин аккаунта Minecraft или свой с `value` и `signature`. Если такого аккаунта нет, выполняется `else`. |
| `{"rank": "vip", "days": "30"}`, `{"unrank": "vip"}` | Выдаёт или забирает ранг модуля **Ranks**. Игрок может выдавать только ранги ниже своего. |
| `{"dash": "maintenance on"}` | Что-то в Dash: `maintenance`, `restart`, `backup`, `announce`, `switch`, `kick` или `ticket`. Игроку нужен связанный аккаунт Dash, у которого есть на это право. |
| `{"open": "workbench"}` | Также `enderchest` и `trash`. |
| `{"menu": "title", "items": [{"item": "'diamond'", "name": "text", "lore": "text", "do": [...]}]}` | Меню с кнопками. У кнопки также могут быть `"each": "row", "in": "settings.goods"` (по кнопке на каждую запись), `"slot": "5"`, `"when"` и `"close": true`. `click` — это left, right или shift. |
| `{"earn": "100"}`, `{"charge": "50", "else": [...]}` | Деньги. Если их не хватает, выполняется `else` и запуск заканчивается. |
| `{"take": "'diamond 3'", "else": [...]}` | Забирает предметы таким же образом. |
| `{"perform": "spawn"}` | Игрок выполняет команду со своими правами. |
| `{"health": "20"}`, `{"food": "20"}`, `{"levels": "5"}`, `{"xp": "50"}` | Задаёт сердца, голод и уровень, даёт опыт. |
| `{"hurt": "4"}`, `{"burn": "3"}`, `{"push": "1", "forward": "0.5"}` | Наносит урон, поджигает на несколько секунд, подбрасывает вверх и вперёд. |
| `{"equip": "'iron_helmet'", "slot": "'head'"}`, `{"clearitems": true}` | Надевает предмет, очищает инвентарь. |
| `{"respawnpoint": "player.place"}` | Где возрождается игрок. |
| `{"block": "stone", "at": "place"}`, `{"fill": "glass", "from": "place", "to": "place"}` | Изменяет блоки, до 20 000 за раз. |
| `{"summon": "zombie", "at": "place", "count": "3", "name": "text"}`, `{"drop": "'diamond 3'", "at": "place"}` | Создаёт существ, выбрасывает предметы. |
| `{"explode": "2", "at": "place", "breaks": "false"}`, `{"lightning": "place", "harm": "false"}` | Взрыв и молния. |
| `{"weather": "rain"}`, `{"clock": "18:00"}` | Погода (ясно, дождь, гроза) и время в игре. |
| `{"discord": "text", "to": "settings.channel", "name": "text"}` | Сообщение в канал Discord. |
| `{"kick": "text"}`, `{"skipnight": true}`, `{"log": "text"}` | Выгнать, пропустить ночь, записать в журнал модуля. |

## Тексты и формулы

Тексты могут содержать цвета (`&a`, `&#ff8800`), значения (`{player.name}`) и ссылки: `[[Click me|/spawn]]`. Чтобы получить фигурную скобку, напишите `{{`. То, что вводят игроки, всегда вставляется как простой текст. Текст или строка, которая начинается с `{?player.op}`, видна только пока эта формула верна.

Формулы понимают `+ - * / %`, `== != < <= > >=`, `&& || !`, `a ? b : c`, `'text'`, `[lists]`, `a.b` и `a[b]`.

| Имя | Содержит |
| --- | --- |
| `player` | `name id world x y z place health maxhealth food level ping mode op flying canfly sneaking sleeping vanished frozen god idle playtime kills deaths money balance biome item itemname itemamount offhand below target targetplace sprinting swimming gliding burning wet ground riding exp freeslots mobkills rank rankid ranks rankplace prefix suffix role team teamtag nick nickname realname` |
| `settings`, `texts` | Ваши настройки и тексты. |
| `data.player`, `data.server`, `data.all` | Сохранённые значения: игрока, сервера и всех (строки с `id`, `name` и `data`). |
| `session.player`, `session.server` | Значения до выхода игрока или остановки модуля. |
| `server` | `online max tps world worlds time night weather bank` |

Функции: `count has keys values entries first last join split where sort top nested pick plus lower upper trim contains starts ends replace slice round floor min max abs number text random time now date either id distance place color plain online player can dataof sessionof inventory money price richest command known ranks hasrank mayrank`

Числа и тексты: `ceil sqrt power sin cos sum average commas short bar times title isnumber`. Списки: `range reverse shuffle unique without find part map luck`. Места: `offset ahead center area around inside block biome surface mobs near`. Предметы: `carries`.

Примеры: `where(online(), 'sleeping')`, `can(player, 'others')`, `dataof(target).points`, `time(90)` даёт `1m 30s`, `top(data.all, 'data.points', 10)`, `inside(player, around(data.server.spot, 20))`, `luck(settings.prizes, 'luck')`.

## Свои блоки

```json
"blocks": [{ "name": "reward", "args": ["who", "amount"], "do": [
  { "earn": "amount", "for": "who" },
  { "answer": "who.money" }] }]
```

Используйте его с помощью `{"call": "reward", "with": {"who": "player", "amount": "10"}}`. Значения, запомненные внутри, остаются внутри.

## Ваша собственная страница

`page` — это полноценная HTML-страница со своим оформлением. Она работает в закрытом фрейме: без доступа к Dash, без cookie и без сети. Объект `dashModule` содержит `name`, `version`, `state`, `settings` и `data` (значения из `data.server`).

## Ограничения

Запуск завершается после 10 000 шагов или 100 мс (ожидание не считается). После 20 ошибок за минуту Dash выключает модуль и показывает причину.
