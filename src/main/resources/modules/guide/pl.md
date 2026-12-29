# Tworzenie modułów Dash

Moduł to jeden plik JSON. Nie zawiera kodu programu: składasz gotowe kroki, a Dash je wykonuje. Ten sam plik działa na Paper, NeoForge i Fabric.

1. W Dash otwórz **Moduły** i pobierz przykładowy plik.
2. Zmień go w dowolnym edytorze tekstu.
3. Dodaj go w sekcji **Twoje moduły**. Dash sprawdzi plik i powie, co jest nie tak i gdzie.
4. Naciśnij **Najpierw wypróbuj samodzielnie** i wpisz swoją nazwę gracza. Tylko ty zauważysz moduł, używa on osobnych danych, a komendy konsoli są tylko zapisywane w dzienniku. Gdy wszystko działa, naciśnij **Włącz dla wszystkich**.

Aby zmienić moduł, dodaj ponownie nowy plik. Ustawienia i dane pozostaną.

## Plik

| Klucz | Znaczenie |
| --- | --- |
| `format` | Zawsze `1`. |
| `id` | Krótka nazwa, na przykład `lucky-coin`: a-z, 0-9 i `-`. Nigdy się nie zmienia. |
| `name`, `version`, `author`, `about` | Wyświetlane w Dash. |
| `icon` | Nazwa z Material Symbols od Google, na przykład `redeem`. |
| `category` | `Team`, `Teleport`, `Players`, `Server`, `Fun` lub `Other`. |
| `settings` | Co administratorzy mogą zmienić w Dash. |
| `permissions` | Dodatkowe uprawnienia: `{"id": "others", "label": "Use it for others", "who": "team"}`. |
| `commands`, `events`, `timers` | Kiedy coś się dzieje. |
| `lists` | Listy na stronie modułu, z przyciskami. |
| `texts`, `languages` | Teksty dla graczy i ich tłumaczenia. |
| `page` | Opcjonalnie: własna strona HTML. |
| `share` | `true`: admini mogą utrzymywać `data.player` tak samo na wszystkich serwerach jednego NeoDash. |

Klucz `"//"` może w dowolnym miejscu zawierać komentarz.

## Ustawienia

`{"id": "max", "type": "number", "label": "Homes per player", "help": "...", "default": 3, "min": 1, "max": 100}`

Typy: `text` (jeden wiersz z kolorami i wartościami), `lines` (kilka), `number`, `toggle`, `choice` (z `options`), `word`, `words` (zwykły tekst bez wartości), `commands` (komendy konsoli, tylko dla kroku `run`) i `table` (wiersze, z `columns`). Dzięki `"pick": "items"` (lub `item`, `sound`, `worlds`) admini wybierają z obrazków lub nazw, zamiast pisać.

## Polecenia, zdarzenia i zegary

```json
{ "name": "heal", "aliases": ["h"], "about": "Fill up all hearts", "who": "team", "cooldown": "60",
  "args": [{ "name": "target", "type": "player", "optional": true }],
  "do": [{ "heal": true, "for": "either(target, player)" }] }
```

* `who`: `everyone`, `team` (operatorzy) lub `nobody`. Administratorzy mogą to zmienić. Pluginy uprawnień mogą używać `dash.module.<id>.<command>`.
* Typy `args`: `word`, `number`, `player`, `account` (gracz z pieniędzmi, online lub nie) i `text` dla wszystkiego, co następuje. `suggest` to formuła z listą.
* `console: true` zezwala na polecenie w konsoli. Tam `player` jest puste.
* `cooldown` to formuła z sekundami. Uprawnienie `nowait` pomija czekanie.

`{"on": "join", "do": [...]}`. Zdarzenia i ich wartości:

| Zdarzenie | Wartości |
| --- | --- |
| `start`, `stop` | Moduł zostaje włączony lub wyłączony. |
| `join` | `event.first`. Krok `message` zmienia wiadomość o dołączeniu. |
| `quit`, `death` | `event.place`, `event.killer` i `event.text` przy śmierci. `message` zmienia wiadomość. |
| `chat` | `event.message`. Użyj `format`, aby zmienić wygląd, lub `cancel`, aby ją zatrzymać. |
| `respawn` | `event.bed` |
| `teleport` | `event.from`, `event.to` |
| `bed`, `sneak` | `event.sneaking` |

`{"seconds": 10, "for": "players", "do": [...]}` działa dla każdego gracza, a z `"for": "server"` tylko raz.

## Kroki

Każdy krok może mieć `"when": "formula"`. Kroki dla graczy działają na gracza, który je uruchomił, lub na `"for": "formula"`.

| Krok | Co robi |
| --- | --- |
| `{"tell": "text"}` | Wiadomość do gracza. |
| `{"fail": "text"}` | Wiadomość, a potem koniec. |
| `{"broadcast": "text", "node": "use"}` | Wiadomość do wszystkich lub tylko do osób z uprawnieniem. |
| `{"if": "formula", "then": [...], "else": [...]}` | Decyzja. |
| `{"each": "name", "in": "list", "do": [...]}` | Powtórz dla każdej wartości. |
| `{"let": "name", "be": "formula"}` | Zapamiętaj wartość na czas tego przebiegu. |
| `{"set": "data.player.points", "to": "5"}` | Zapisz wartość. `add` (z `by`) dodaje, `remove` usuwa. |
| `{"wait": "3"}`, `{"stop": true}` | Poczekaj kilka sekund lub zakończ tutaj. |
| `{"command": "give {player.name} bread"}` | Polecenie konsoli. Pierwsze słowo jest stałe; polecenia takie jak `op` lub `stop` są niedozwolone. |
| `{"run": "settings.commands"}` | Polecenia konsoli z ustawienia. |
| `{"teleport": "place", "who": "player", "warmup": "3", "warmupText": "...", "movedText": "..."}` | Teleportacja do miejsca lub gracza. |
| `{"spread": "5000", "min": "500", "world": "'world'"}` | Teleportacja do losowego bezpiecznego miejsca. |
| `heal`, `feed`, `fly`, `god`, `freeze`, `vanish` | Włącz lub wyłącz za pomocą formuły: `{"fly": "true"}`. |
| `{"speed": "3"}`, `{"mode": "adventure"}` | Prędkość od 1 do 10, tryb gry. |
| `{"give": "'diamond_sword 1 sharpness:2 name:My_Sword'"}` | Jeden przedmiot lub lista. |
| `{"effect": "minecraft:speed", "seconds": "30", "level": "2"}` | Efekt mikstury. |
| `{"title": "text", "subtitle": "text", "seconds": "3"}`, `{"actionbar": "text"}` | Tekst na ekranie. |
| `{"sound": "entity.player.levelup", "volume": "1", "pitch": "1"}` | Dźwięk. |
| `{"sidebar": "title", "lines": "settings.lines"}`, `{"sidebar": false}` | Tablica po prawej stronie. |
| `{"tablist": "text above", "footer": "text below"}`, `{"tabname": "text"}` | Lista graczy. |
| `{"open": "workbench"}` | Także `enderchest` i `trash`. |
| `{"menu": "title", "items": [{"item": "'diamond'", "name": "text", "lore": "text", "do": [...]}]}` | Menu do klikania. Przycisk może też mieć `"each": "row", "in": "settings.goods"` (jeden przycisk na pozycję), `"slot": "5"`, `"when"` i `"close": true`. `click` to left, right lub shift. |
| `{"earn": "100"}`, `{"charge": "50", "else": [...]}` | Pieniądze. Gdy jest ich za mało, uruchamia się `else` i działanie się kończy. |
| `{"take": "'diamond 3'", "else": [...]}` | Zabiera przedmioty w ten sam sposób. |
| `{"perform": "spawn"}` | Gracz uruchamia komendę ze swoimi uprawnieniami. |
| `{"kick": "text"}`, `{"skipnight": true}`, `{"log": "text"}` | Wyrzuć gracza, pomiń noc, zapisz w dzienniku modułu. |

## Teksty i formuły

Teksty mogą zawierać kolory (`&a`, `&#ff8800`), wartości (`{player.name}`) i linki: `[[Click me|/spawn]]`. Wpisz `{{`, aby uzyskać nawias klamrowy. To, co wpisują gracze, jest zawsze wstawiane jako zwykły tekst.

Formuły znają `+ - * / %`, `== != < <= > >=`, `&& || !`, `a ? b : c`, `'text'`, `[lists]`, `a.b` i `a[b]`.

| Nazwa | Zawiera |
| --- | --- |
| `player` | `name id world x y z place health maxhealth food level ping mode op flying canfly sneaking sleeping vanished frozen god idle playtime kills deaths money balance` |
| `settings`, `texts` | Twoje ustawienia i teksty. |
| `data.player`, `data.server`, `data.all` | Zapisane wartości: gracza, serwera i wszystkich (wiersze z `id`, `name` i `data`). |
| `session.player`, `session.server` | Wartości do czasu wyjścia gracza lub zatrzymania modułu. |
| `server` | `online max tps world worlds time night bank` |

Funkcje: `count has keys values entries first last join split where sort top nested pick plus lower upper trim contains starts ends replace slice round floor min max abs number text random time now date either id distance place color plain online player can dataof sessionof inventory money price richest command`

Przykłady: `where(online(), 'sleeping')`, `can(player, 'others')`, `dataof(target).points`, `time(90)` daje `1m 30s`, `top(data.all, 'data.points', 10)`.

## Własna strona

`page` to pełna strona HTML z własnym wyglądem. Działa w zamkniętej ramce: bez dostępu do Dash, bez plików cookie i bez sieci. Obiekt `dashModule` zawiera `name`, `version`, `state`, `settings` i `data` (wartości z `data.server`).

## Limity

Przebieg kończy się po 10 000 kroków lub 100 ms (czekanie się nie liczy). Po 20 błędach w ciągu minuty Dash wyłącza moduł i pokazuje przyczynę.
