# Dash-Module bauen

Ein Modul ist eine JSON-Datei. Sie enthält keinen Programmcode: Du setzt fertige Schritte zusammen, und Dash führt sie aus. Dieselbe Datei läuft auf Paper, NeoForge und Fabric.

1. Öffne in Dash **Module** und lade die Beispieldatei herunter.
2. Ändere sie mit einem beliebigen Texteditor.
3. Füge sie unter **Deine eigenen Module** hinzu. Dash prüft die Datei und sagt dir, was wo nicht stimmt.
4. Drücke **Erst allein testen** und gib deinen eigenen Spielernamen ein. Nur du merkst etwas vom Modul, es nutzt eigene Daten, und Konsolenbefehle landen nur im Protokoll. Wenn alles klappt, drücke **Für alle einschalten**.

Um ein Modul zu ändern, füge die neue Datei noch einmal hinzu. Einstellungen und Daten bleiben.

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
| `lists` | Listen auf der Seite des Moduls, mit Knöpfen. |
| `texts`, `languages` | Texte für Spieler und ihre Übersetzungen. |
| `page` | Freiwillig: deine eigene HTML-Seite. |
| `share` | `true`: Admins können `data.player` auf allen Servern eines NeoDash gleich halten. |

Der Schlüssel `"//"` kann überall einen Kommentar enthalten.

## Einstellungen

`{"id": "max", "type": "number", "label": "Homes per player", "help": "...", "default": 3, "min": 1, "max": 100}`

Arten: `text` (eine Zeile mit Farben und Werten), `lines` (mehrere), `number`, `toggle`, `choice` (mit `options`), `word`, `words` (einfacher Text ohne Werte), `commands` (Konsolenbefehle, nur für den Schritt `run`) und `table` (Zeilen, mit `columns`). Mit `"pick": "items"` (oder `item`, `sound`, `worlds`) wählen Admins aus Bildern oder Namen aus, statt zu tippen.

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

`{"seconds": 10, "for": "players", "do": [...]}` läuft für jeden Spieler, mit `"for": "server"` nur einmal.

## Schritte

Jeder Schritt kann `"when": "formula"` haben. Schritte für Spieler wirken auf den Spieler, der sie ausgelöst hat, oder auf `"for": "formula"`.

| Schritt | Was er macht |
| --- | --- |
| `{"tell": "text"}` | Nachricht an den Spieler. |
| `{"fail": "text"}` | Nachricht, danach ist Schluss. |
| `{"broadcast": "text", "node": "use"}` | Nachricht an alle oder nur an die mit einem Recht. |
| `{"if": "formula", "then": [...], "else": [...]}` | Eine Entscheidung. |
| `{"each": "name", "in": "list", "do": [...]}` | Für jeden Wert wiederholen. |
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
| `{"sidebar": "title", "lines": "settings.lines"}`, `{"sidebar": false}` | Anzeigetafel rechts. |
| `{"tablist": "text above", "footer": "text below"}`, `{"tabname": "text"}` | Spielerliste. |
| `{"open": "workbench"}` | Auch `enderchest` und `trash`. |
| `{"menu": "title", "items": [{"item": "'diamond'", "name": "text", "lore": "text", "do": [...]}]}` | Ein Menü zum Anklicken. Ein Knopf kann auch `"each": "row", "in": "settings.goods"` haben (ein Knopf pro Eintrag), `"slot": "5"`, `"when"` und `"close": true`. `click` ist left, right oder shift. |
| `{"earn": "100"}`, `{"charge": "50", "else": [...]}` | Geld. Reicht es nicht, läuft `else`, und danach ist Schluss. |
| `{"take": "'diamond 3'", "else": [...]}` | Nimmt Gegenstände, auf dieselbe Art. |
| `{"perform": "spawn"}` | Der Spieler führt einen Befehl aus, mit seinen eigenen Rechten. |
| `{"kick": "text"}`, `{"skipnight": true}`, `{"log": "text"}` | Kicken, die Nacht überspringen, ins Protokoll des Moduls schreiben. |

## Texte und Formeln

Texte können Farben (`&a`, `&#ff8800`), Werte (`{player.name}`) und Links enthalten: `[[Click me|/spawn]]`. Schreibe `{{` für eine geschweifte Klammer. Was Spieler tippen, wird immer als einfacher Text eingefügt.

Formeln kennen `+ - * / %`, `== != < <= > >=`, `&& || !`, `a ? b : c`, `'text'`, `[lists]`, `a.b` und `a[b]`.

| Name | Enthält |
| --- | --- |
| `player` | `name id world x y z place health maxhealth food level ping mode op flying canfly sneaking sleeping vanished frozen god idle playtime kills deaths money balance` |
| `settings`, `texts` | Deine Einstellungen und Texte. |
| `data.player`, `data.server`, `data.all` | Gespeicherte Werte: des Spielers, des Servers und von allen (Zeilen mit `id`, `name` und `data`). |
| `session.player`, `session.server` | Werte, bis der Spieler geht oder das Modul stoppt. |
| `server` | `online max tps world worlds time night bank` |

Funktionen: `count has keys values entries first last join split where sort top nested pick plus lower upper trim contains starts ends replace slice round floor min max abs number text random time now date either id distance place color plain online player can dataof sessionof inventory money price richest command`

Beispiele: `where(online(), 'sleeping')`, `can(player, 'others')`, `dataof(target).points`, `time(90)` ergibt `1m 30s`, `top(data.all, 'data.points', 10)`.

## Deine eigene Seite

`page` ist eine vollständige HTML-Seite mit eigenem Aussehen. Sie läuft in einem abgeschlossenen Rahmen: kein Zugriff auf Dash, keine Cookies und kein Netzwerk. Das Objekt `dashModule` enthält `name`, `version`, `state`, `settings` und `data` (die Werte in `data.server`).

## Grenzen

Ein Durchlauf endet nach 10.000 Schritten oder 100 ms (Warten zählt nicht). Nach 20 Fehlern in einer Minute schaltet Dash das Modul aus und zeigt den Grund.
