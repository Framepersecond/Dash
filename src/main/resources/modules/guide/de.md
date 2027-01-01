# Dash-Module bauen

Ein Modul ist eine JSON-Datei. Sie enthält keinen Programmcode: Du setzt fertige Schritte zusammen, und Dash führt sie aus. Dieselbe Datei läuft auf Paper, NeoForge und Fabric.

1. Öffne in Dash **Module** und lade die Beispieldatei herunter.
2. Ändere sie mit einem beliebigen Texteditor.
3. Füge sie unter **Deine eigenen Module** hinzu. Dash prüft die Datei und sagt dir, was wo nicht stimmt.
4. Drücke **Erst allein testen** und gib deinen eigenen Spielernamen ein. Nur du merkst etwas vom Modul, es nutzt eigene Daten, und Konsolenbefehle landen nur im Protokoll. Wenn alles klappt, drücke **Für alle einschalten**.

Um ein Modul zu ändern, füge die neue Datei noch einmal hinzu. Einstellungen und Daten bleiben.

Du musst die Datei nicht selbst schreiben: Der **erweiterte Baukasten** öffnet jedes Modul und zeigt es als Karten mit Linien (**Trails**) oder als Blöcke. Sein Knopf **Code** zeigt die Datei.

## Die Datei

| Schlüssel | Bedeutung |
| --- | --- |
| `format` | Immer `1`. |
| `id` | Kurzer Name, zum Beispiel `lucky-coin`: a-z, 0-9 und `-`. Er ändert sich nie. |
| `name`, `version`, `author`, `about` | Wird in Dash angezeigt. |
| `icon` | Ein Name aus Googles Material Symbols, zum Beispiel `redeem`. |
| `category` | `Team`, `Teleport`, `Players`, `Server`, `Fun` oder `Other`. |
| `settings` | Was Admins in Dash ändern können. |
| `permissions` | Zusätzliche Rechte: `{"id": "others", "label": "Use it for others", "who": "team"}`. |
| `commands`, `events`, `timers` | Wann etwas passiert. |
| `blocks` | Deine eigenen Schritte mit einem Namen, siehe unten. |
| `lists` | Listen auf der Seite des Moduls, mit Knöpfen. |
| `texts`, `languages` | Texte für Spieler und ihre Übersetzungen. |
| `page` | Freiwillig: deine eigene HTML-Seite. |
| `share` | `true`: Admins können `data.player` auf allen Servern eines NeoDash gleich halten. |

Der Schlüssel `"//"` kann überall einen Kommentar enthalten.

## Einstellungen

`{"id": "max", "type": "number", "label": "Homes per player", "help": "...", "default": 3, "min": 1, "max": 100}`

Arten: `text` (eine Zeile mit Farben und Werten), `lines` (mehrere), `number`, `toggle`, `choice` (mit `options` und `names`), `word`, `words` (einfacher Text ohne Werte), `commands` (Konsolenbefehle, nur für den Schritt `run`) und `table` (Zeilen, mit `columns`). `webhook` ist die geheime Adresse eines Discord-Kanals, nur für den Schritt `discord`. Mit `"pick": "items"` (oder `item`, `sound`, `worlds`, `group`) wählen Admins aus Bildern oder Namen aus, statt zu tippen.

## Befehle, Ereignisse und Zeitgeber

```json
{ "name": "heal", "aliases": ["h"], "about": "Fill up all hearts", "who": "team", "cooldown": "60",
  "args": [{ "name": "target", "type": "player", "optional": true }],
  "do": [{ "heal": true, "for": "either(target, player)" }] }
```

* `who`: `everyone`, `team` (Operatoren) oder `nobody`. Admins können es ändern. Rechte-Plugins können `dash.module.<id>.<command>` nutzen.
* Arten für `args`: `word`, `number`, `player`, `account` (ein Spieler mit Geld, online oder nicht) und `text` für alles, was danach kommt. `suggest` ist eine Formel mit einer Liste.
* `console: true` erlaubt den Befehl in der Konsole. Dort ist `player` leer.
* `cooldown` ist eine Formel mit Sekunden. Das Recht `nowait` überspringt die Wartezeit.

`{"on": "join", "do": [...]}`. Ereignisse und ihre Werte:

| Ereignis | Werte |
| --- | --- |
| `start`, `stop` | Das Modul wird ein- oder ausgeschaltet. |
| `join` | `event.first`. Der Schritt `message` ändert die Beitrittsnachricht. |
| `quit`, `death` | `event.place`, `event.killer` und `event.text` bei einem Tod. `message` ändert die Nachricht. |
| `chat` | `event.message`. Nutze `format` für das Aussehen oder `cancel`, um sie zu stoppen. |
| `respawn` | `event.bed` |
| `teleport` | `event.from`, `event.to` |
| `bed`, `sneak` | `event.sneaking` |
| `break`, `place` | `event.block`, `event.place` |
| `click` | Ein Rechtsklick: `event.block`, `event.item`, `event.place`. |
| `attack`, `talk`, `kill` | `event.type`, `event.name`, `event.place` und `event.player`, wenn es ein Spieler war. |
| `hurt` | `event.amount`, `event.cause`, `event.type`, `event.player` |
| `eat`, `craft`, `pickup`, `drop`, `fish` | `event.item`, `event.amount` |
| `advancement` | `event.title`, `event.id` |
| `typed` | Jeder Befehl: `event.command`, `event.text`. Passwörter werden nie weitergegeben. |
| `level`, `world` | `event.from`, `event.to` |
| `sprint`, `swim`, `glide` | `event.on` |
| `day`, `night` | Der Tag oder die Nacht beginnt. |
| `enter`, `leave` | Braucht `"area": "around(data.server.spot, 10)"`. |
| `signal` | Braucht `"name": "go"`. Der Wert ist `event.value`. |

`{"seconds": 10, "for": "players", "do": [...]}` läuft für jeden Spieler, mit `"for": "server"` nur einmal. `{"at": ["18:00"], "days": ["fri", "sat"], "do": [...]}` läuft zu Uhrzeiten.

Der Schritt `cancel` stoppt auch `break`, `place`, `click`, `attack`, `talk`, `hurt` und `typed`. Jedes Ereignis kann `"when": "formula"` haben.

## Schritte

Jeder Schritt kann `"when": "formula"` haben. Schritte für Spieler wirken auf den Spieler, der sie ausgelöst hat, oder auf `"for": "formula"`.

| Schritt | Was er macht |
| --- | --- |
| `{"tell": "text"}` | Nachricht an den Spieler. |
| `{"fail": "text"}` | Nachricht, danach ist Schluss. |
| `{"broadcast": "text", "node": "use"}` | Nachricht an alle oder nur an die mit einem Recht. |
| `{"if": "formula", "then": [...], "else": [...]}` | Eine Entscheidung. |
| `{"each": "name", "in": "list", "do": [...]}` | Für jeden Wert wiederholen. |
| `{"repeat": "5", "as": "i", "do": [...]}`, `{"while": "formula", "do": [...]}` | Wiederholt einige Male oder solange etwas wahr ist. `break` verlässt die Schleife, `next` macht mit der nächsten Runde weiter. |
| `{"later": "10", "do": [...]}` | Macht etwas später, ohne darauf zu warten. |
| `{"send": "go", "with": "5"}` | Startet alle `signal`-Ereignisse mit diesem Namen im Modul. |
| `{"call": "name", "with": {"who": "player"}, "into": "result"}` | Führt deinen eigenen Block aus. `answer` gibt einen Wert zurück: `{"answer": "5"}`. |
| `{"let": "name", "be": "formula"}` | Einen Wert für diesen Durchlauf merken. |
| `{"set": "data.player.points", "to": "5"}` | Einen Wert speichern. `add` (mit `by`) zählt hoch, `remove` löscht. |
| `{"wait": "3"}`, `{"stop": true}` | Einige Sekunden warten oder hier aufhören. |
| `{"command": "give {player.name} bread"}` | Konsolenbefehl. Das erste Wort ist fest; Befehle wie `op` oder `stop` sind nicht erlaubt. |
| `{"run": "settings.commands"}` | Konsolenbefehle aus einer Einstellung. |
| `{"teleport": "place", "who": "player", "warmup": "3", "warmupText": "...", "movedText": "..."}` | Zu einem Ort oder Spieler teleportieren. |
| `{"spread": "5000", "min": "500", "world": "'world'"}` | An einen zufälligen sicheren Ort teleportieren. |
| `heal`, `feed`, `fly`, `god`, `freeze`, `vanish` | An oder aus mit einer Formel: `{"fly": "true"}`. |
| `{"speed": "3"}`, `{"mode": "adventure"}` | Geschwindigkeit von 1 bis 10, Spielmodus. |
| `{"give": "'diamond_sword 1 sharpness:2 name:My_Sword'"}` | Ein Gegenstand oder eine Liste. |
| `{"effect": "minecraft:speed", "seconds": "30", "level": "2"}` | Trankeffekt. |
| `{"title": "text", "subtitle": "text", "seconds": "3"}`, `{"actionbar": "text"}` | Text auf dem Bildschirm. |
| `{"sound": "entity.player.levelup", "volume": "1", "pitch": "1"}` | Ton. |
| `{"bossbar": "text", "color": "red", "progress": "50"}`, `{"bossbar": false}` | Leiste oben. |
| `{"particle": "heart", "at": "player.place", "count": "10", "spread": "0.5", "motion": "0"}` | Partikel. |
| `{"sidebar": "title", "lines": "settings.lines", "animation": "wave"}`, `{"sidebar": false}` | Anzeigetafel rechts. Der Titel kann sich bewegen: `wave`, `rainbow`, `blink` oder `type`. |
| `{"tablist": "text above", "footer": "text below"}`, `{"tabname": "text"}` | Spielerliste. |
| `{"nametag": "&6[VIP] ", "suffix": "text", "order": "10"}`, `{"nametag": false}` | Text um den Namen, über dem Kopf und in der Spielerliste. Ein kleinerer Wert bei `order` steht weiter oben in der Liste. |
| `{"nick": "&dFoxy"}`, `{"nick": false}` | Zeigt den Spieler anderen mit einem anderen Namen. |
| `{"skin": "Notch", "else": [...]}`, `{"skin": false}` | Skin eines Minecraft-Kontos oder ein eigener mit `value` und `signature`. Gibt es das Konto nicht, läuft `else`. |
| `{"rank": "vip", "days": "30"}`, `{"unrank": "vip"}` | Gibt oder nimmt einen Rang des Moduls **Ranks**. Ein Spieler kann nur Ränge unter seinem eigenen geben. |
| `{"dash": "maintenance on"}` | Etwas in Dash: `maintenance`, `restart`, `backup`, `announce`, `switch`, `kick` oder `ticket`. Der Spieler braucht ein verknüpftes Dash-Konto, das es darf. |
| `{"open": "workbench"}` | Auch `enderchest` und `trash`. |
| `{"menu": "title", "items": [{"item": "'diamond'", "name": "text", "lore": "text", "do": [...]}]}` | Ein Menü zum Anklicken. Ein Knopf kann auch `"each": "row", "in": "settings.goods"` haben (ein Knopf pro Eintrag), `"slot": "5"`, `"when"` und `"close": true`. `click` ist left, right oder shift. |
| `{"earn": "100"}`, `{"charge": "50", "else": [...]}` | Geld. Reicht es nicht, läuft `else`, und danach ist Schluss. |
| `{"take": "'diamond 3'", "else": [...]}` | Nimmt Gegenstände, auf dieselbe Art. |
| `{"perform": "spawn"}` | Der Spieler führt einen Befehl aus, mit seinen eigenen Rechten. |
| `{"health": "20"}`, `{"food": "20"}`, `{"levels": "5"}`, `{"xp": "50"}` | Herzen, Hunger und Level setzen, Erfahrung geben. |
| `{"hurt": "4"}`, `{"burn": "3"}`, `{"push": "1", "forward": "0.5"}` | Verletzen, einige Sekunden brennen lassen, nach oben und vorne schleudern. |
| `{"equip": "'iron_helmet'", "slot": "'head'"}`, `{"clearitems": true}` | Etwas anziehen, das Inventar leeren. |
| `{"respawnpoint": "player.place"}` | Wo der Spieler wieder einsteigt. |
| `{"block": "stone", "at": "place"}`, `{"fill": "glass", "from": "place", "to": "place"}` | Blöcke ändern, bis zu 20.000 auf einmal. |
| `{"summon": "zombie", "at": "place", "count": "3", "name": "text"}`, `{"drop": "'diamond 3'", "at": "place"}` | Kreaturen erzeugen, Gegenstände fallen lassen. |
| `{"explode": "2", "at": "place", "breaks": "false"}`, `{"lightning": "place", "harm": "false"}` | Explosion und Blitz. |
| `{"weather": "rain"}`, `{"clock": "18:00"}` | Wetter (klar, Regen, Gewitter) und Zeit im Spiel. |
| `{"discord": "text", "to": "settings.channel", "name": "text"}` | Nachricht in einen Discord-Kanal. |
| `{"kick": "text"}`, `{"skipnight": true}`, `{"log": "text"}` | Kicken, die Nacht überspringen, ins Protokoll des Moduls schreiben. |

## Texte und Formeln

Texte können Farben (`&a`, `&#ff8800`), Werte (`{player.name}`) und Links enthalten: `[[Click me|/spawn]]`. Schreib `{{` für eine geschweifte Klammer. Was Spieler eingeben, wird immer als einfacher Text eingefügt. Ein Text oder eine Zeile, die mit `{?player.op}` beginnt, ist nur da, solange diese Formel wahr ist.

Formeln kennen `+ - * / %`, `== != < <= > >=`, `&& || !`, `a ? b : c`, `'text'`, `[lists]`, `a.b` und `a[b]`.

| Name | Enthält |
| --- | --- |
| `player` | `name id world x y z place health maxhealth food level ping mode op flying canfly sneaking sleeping vanished frozen god idle playtime kills deaths money balance biome item itemname itemamount offhand below target targetplace sprinting swimming gliding burning wet ground riding exp freeslots mobkills rank rankid ranks rankplace prefix suffix role team teamtag nick nickname realname` |
| `settings`, `texts` | Deine Einstellungen und Texte. |
| `data.player`, `data.server`, `data.all` | Gespeicherte Werte: des Spielers, des Servers und von allen (Zeilen mit `id`, `name` und `data`). |
| `session.player`, `session.server` | Werte, bis der Spieler geht oder das Modul stoppt. |
| `server` | `online max tps world worlds time night weather bank` |

Funktionen: `count has keys values entries first last join split where sort top nested pick plus lower upper trim contains starts ends replace slice round floor min max abs number text random time now date either id distance place color plain online player can dataof sessionof inventory money price richest command known ranks hasrank mayrank`

Zahlen und Texte: `ceil sqrt power sin cos sum average commas short bar times title isnumber`. Listen: `range reverse shuffle unique without find part map luck`. Orte: `offset ahead center area around inside block biome surface mobs near`. Gegenstände: `carries`.

Beispiele: `where(online(), 'sleeping')`, `can(player, 'others')`, `dataof(target).points`, `time(90)` ergibt `1m 30s`, `top(data.all, 'data.points', 10)`, `inside(player, around(data.server.spot, 20))`, `luck(settings.prizes, 'luck')`.

## Deine eigenen Blöcke

```json
"blocks": [{ "name": "reward", "args": ["who", "amount"], "do": [
  { "earn": "amount", "for": "who" },
  { "answer": "who.money" }] }]
```

Benutze ihn mit `{"call": "reward", "with": {"who": "player", "amount": "10"}}`. Werte, die du darin merkst, bleiben darin.

## Deine eigene Seite

`page` ist eine vollständige HTML-Seite mit eigenem Aussehen. Sie läuft in einem abgeschlossenen Rahmen: kein Zugriff auf Dash, keine Cookies und kein Netzwerk. Das Objekt `dashModule` enthält `name`, `version`, `state`, `settings` und `data` (die Werte in `data.server`).

## Grenzen

Ein Durchlauf endet nach 10.000 Schritten oder 100 ms (Warten zählt nicht). Nach 20 Fehlern in einer Minute schaltet Dash das Modul aus und zeigt den Grund.
