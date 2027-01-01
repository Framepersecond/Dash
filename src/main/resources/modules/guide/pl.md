# Tworzenie modułów Dash

Moduł to jeden plik JSON. Nie zawiera kodu programu: składasz gotowe kroki, a Dash je wykonuje. Ten sam plik działa na Paper, NeoForge i Fabric.

1. W Dash otwórz **Moduły** i pobierz przykładowy plik.
2. Zmień go w dowolnym edytorze tekstu.
3. Dodaj go w sekcji **Twoje moduły**. Dash sprawdzi plik i powie, co jest nie tak i gdzie.
4. Naciśnij **Najpierw wypróbuj samodzielnie** i wpisz swoją nazwę gracza. Tylko ty zauważysz moduł, używa on osobnych danych, a komendy konsoli są tylko zapisywane w dzienniku. Gdy wszystko działa, naciśnij **Włącz dla wszystkich**.

Aby zmienić moduł, dodaj ponownie nowy plik. Ustawienia i dane pozostaną.

Nie musisz samodzielnie pisać pliku: **kreator zaawansowany** otwiera każdy moduł i pokazuje go jako karty połączone liniami (**Trails**) albo jako bloki. Jego przycisk **Kod** pokazuje plik.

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
| `blocks` | Twoje własne kroki z nazwą, zobacz poniżej. |
| `lists` | Listy na stronie modułu, z przyciskami. |
| `texts`, `languages` | Teksty dla graczy i ich tłumaczenia. |
| `page` | Opcjonalnie: własna strona HTML. |
| `share` | `true`: admini mogą utrzymywać `data.player` tak samo na wszystkich serwerach jednego NeoDash. |

Klucz `"//"` może w dowolnym miejscu zawierać komentarz.

## Ustawienia

`{"id": "max", "type": "number", "label": "Homes per player", "help": "...", "default": 3, "min": 1, "max": 100}`

Typy: `text` (jeden wiersz z kolorami i wartościami), `lines` (kilka), `number`, `toggle`, `choice` (z `options` i `names`), `word`, `words` (zwykły tekst bez wartości), `commands` (komendy konsoli, tylko dla kroku `run`) i `table` (wiersze, z `columns`). `webhook` to tajny adres kanału Discord, tylko dla kroku `discord`. `"pick": "items"` (lub `item`, `sound`, `worlds`, `group`) pozwala adminom wybierać z obrazków lub nazw zamiast wpisywać.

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
| `break`, `place` | `event.block`, `event.place` |
| `click` | Kliknięcie prawym przyciskiem: `event.block`, `event.item`, `event.place`. |
| `attack`, `talk`, `kill` | `event.type`, `event.name`, `event.place` oraz `event.player`, gdy był to gracz. |
| `hurt` | `event.amount`, `event.cause`, `event.type`, `event.player` |
| `eat`, `craft`, `pickup`, `drop`, `fish` | `event.item`, `event.amount` |
| `advancement` | `event.title`, `event.id` |
| `typed` | Dowolna komenda: `event.command`, `event.text`. Hasła nigdy nie są przekazywane. |
| `level`, `world` | `event.from`, `event.to` |
| `sprint`, `swim`, `glide` | `event.on` |
| `day`, `night` | Zaczyna się dzień lub noc. |
| `enter`, `leave` | Wymaga `"area": "around(data.server.spot, 10)"`. |
| `signal` | Wymaga `"name": "go"`. Wartość to `event.value`. |

`{"seconds": 10, "for": "players", "do": [...]}` działa dla każdego gracza, a z `"for": "server"` tylko raz. `{"at": ["18:00"], "days": ["fri", "sat"], "do": [...]}` działa o porach dnia.

Krok `cancel` zatrzymuje też `break`, `place`, `click`, `attack`, `talk`, `hurt` i `typed`. Każde zdarzenie może mieć `"when": "formula"`.

## Kroki

Każdy krok może mieć `"when": "formula"`. Kroki dla graczy działają na gracza, który je uruchomił, lub na `"for": "formula"`.

| Krok | Co robi |
| --- | --- |
| `{"tell": "text"}` | Wiadomość do gracza. |
| `{"fail": "text"}` | Wiadomość, a potem koniec. |
| `{"broadcast": "text", "node": "use"}` | Wiadomość do wszystkich lub tylko do osób z uprawnieniem. |
| `{"if": "formula", "then": [...], "else": [...]}` | Decyzja. |
| `{"each": "name", "in": "list", "do": [...]}` | Powtórz dla każdej wartości. |
| `{"repeat": "5", "as": "i", "do": [...]}`, `{"while": "formula", "do": [...]}` | Powtarza kilka razy albo dopóki coś jest prawdą. `break` wychodzi z pętli, `next` przechodzi do następnej rundy. |
| `{"later": "10", "do": [...]}` | Robi coś później, bez czekania na to. |
| `{"send": "go", "with": "5"}` | Uruchamia w module wszystkie zdarzenia `signal` o tej nazwie. |
| `{"call": "name", "with": {"who": "player"}, "into": "result"}` | Uruchamia twój własny blok. `answer` zwraca wartość: `{"answer": "5"}`. |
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
| `{"bossbar": "text", "color": "red", "progress": "50"}`, `{"bossbar": false}` | Pasek na górze. |
| `{"particle": "heart", "at": "player.place", "count": "10", "spread": "0.5", "motion": "0"}` | Cząsteczki. |
| `{"sidebar": "title", "lines": "settings.lines", "animation": "wave"}`, `{"sidebar": false}` | Tablica po prawej. Tytuł może się ruszać: `wave`, `rainbow`, `blink` lub `type`. |
| `{"tablist": "text above", "footer": "text below"}`, `{"tabname": "text"}` | Lista graczy. |
| `{"nametag": "&6[VIP] ", "suffix": "text", "order": "10"}`, `{"nametag": false}` | Tekst wokół nazwy, nad głową i na liście graczy. Mniejsze `order` oznacza wyższe miejsce na liście. |
| `{"nick": "&dFoxy"}`, `{"nick": false}` | Pokazuje gracza innym pod inną nazwą. |
| `{"skin": "Notch", "else": [...]}`, `{"skin": false}` | Skórka konta Minecraft albo własna z `value` i `signature`. Gdy nie ma takiego konta, działa `else`. |
| `{"rank": "vip", "days": "30"}`, `{"unrank": "vip"}` | Nadaje lub odbiera rangę z modułu **Ranks**. Gracz może nadawać tylko rangi niższe od własnej. |
| `{"dash": "maintenance on"}` | Coś w Dash: `maintenance`, `restart`, `backup`, `announce`, `switch`, `kick` lub `ticket`. Gracz potrzebuje powiązanego konta Dash, które ma na to pozwolenie. |
| `{"open": "workbench"}` | Także `enderchest` i `trash`. |
| `{"menu": "title", "items": [{"item": "'diamond'", "name": "text", "lore": "text", "do": [...]}]}` | Menu do klikania. Przycisk może też mieć `"each": "row", "in": "settings.goods"` (jeden przycisk na pozycję), `"slot": "5"`, `"when"` i `"close": true`. `click` to left, right lub shift. |
| `{"earn": "100"}`, `{"charge": "50", "else": [...]}` | Pieniądze. Gdy jest ich za mało, uruchamia się `else` i działanie się kończy. |
| `{"take": "'diamond 3'", "else": [...]}` | Zabiera przedmioty w ten sam sposób. |
| `{"perform": "spawn"}` | Gracz uruchamia komendę ze swoimi uprawnieniami. |
| `{"health": "20"}`, `{"food": "20"}`, `{"levels": "5"}`, `{"xp": "50"}` | Ustawia serca, głód i poziom, daje doświadczenie. |
| `{"hurt": "4"}`, `{"burn": "3"}`, `{"push": "1", "forward": "0.5"}` | Zadaje obrażenia, podpala na kilka sekund, wyrzuca w górę i do przodu. |
| `{"equip": "'iron_helmet'", "slot": "'head'"}`, `{"clearitems": true}` | Zakłada przedmiot, opróżnia ekwipunek. |
| `{"respawnpoint": "player.place"}` | Miejsce odrodzenia gracza. |
| `{"block": "stone", "at": "place"}`, `{"fill": "glass", "from": "place", "to": "place"}` | Zmienia bloki, do 20 000 naraz. |
| `{"summon": "zombie", "at": "place", "count": "3", "name": "text"}`, `{"drop": "'diamond 3'", "at": "place"}` | Tworzy stworzenia, upuszcza przedmioty. |
| `{"explode": "2", "at": "place", "breaks": "false"}`, `{"lightning": "place", "harm": "false"}` | Wybuch i piorun. |
| `{"weather": "rain"}`, `{"clock": "18:00"}` | Pogoda (bezchmurnie, deszcz, burza) i czas w grze. |
| `{"discord": "text", "to": "settings.channel", "name": "text"}` | Wiadomość na kanał Discord. |
| `{"kick": "text"}`, `{"skipnight": true}`, `{"log": "text"}` | Wyrzuć gracza, pomiń noc, zapisz w dzienniku modułu. |

## Teksty i formuły

Teksty mogą zawierać kolory (`&a`, `&#ff8800`), wartości (`{player.name}`) i linki: `[[Click me|/spawn]]`. Aby uzyskać nawias klamrowy, wpisz `{{`. To, co wpisują gracze, jest zawsze wstawiane jako zwykły tekst. Tekst lub linijka, która zaczyna się od `{?player.op}`, jest widoczna tylko wtedy, gdy ta formuła jest prawdziwa.

Formuły znają `+ - * / %`, `== != < <= > >=`, `&& || !`, `a ? b : c`, `'text'`, `[lists]`, `a.b` i `a[b]`.

| Nazwa | Zawiera |
| --- | --- |
| `player` | `name id world x y z place health maxhealth food level ping mode op flying canfly sneaking sleeping vanished frozen god idle playtime kills deaths money balance biome item itemname itemamount offhand below target targetplace sprinting swimming gliding burning wet ground riding exp freeslots mobkills rank rankid ranks rankplace prefix suffix role team teamtag nick nickname realname` |
| `settings`, `texts` | Twoje ustawienia i teksty. |
| `data.player`, `data.server`, `data.all` | Zapisane wartości: gracza, serwera i wszystkich (wiersze z `id`, `name` i `data`). |
| `session.player`, `session.server` | Wartości do czasu wyjścia gracza lub zatrzymania modułu. |
| `server` | `online max tps world worlds time night weather bank` |

Funkcje: `count has keys values entries first last join split where sort top nested pick plus lower upper trim contains starts ends replace slice round floor min max abs number text random time now date either id distance place color plain online player can dataof sessionof inventory money price richest command known ranks hasrank mayrank`

Liczby i teksty: `ceil sqrt power sin cos sum average commas short bar times title isnumber`. Listy: `range reverse shuffle unique without find part map luck`. Miejsca: `offset ahead center area around inside block biome surface mobs near`. Przedmioty: `carries`.

Przykłady: `where(online(), 'sleeping')`, `can(player, 'others')`, `dataof(target).points`, `time(90)` daje `1m 30s`, `top(data.all, 'data.points', 10)`, `inside(player, around(data.server.spot, 20))`, `luck(settings.prizes, 'luck')`.

## Twoje własne bloki

```json
"blocks": [{ "name": "reward", "args": ["who", "amount"], "do": [
  { "earn": "amount", "for": "who" },
  { "answer": "who.money" }] }]
```

Użyj go za pomocą `{"call": "reward", "with": {"who": "player", "amount": "10"}}`. Wartości zapamiętane w środku zostają w środku.

## Własna strona

`page` to pełna strona HTML z własnym wyglądem. Działa w zamkniętej ramce: bez dostępu do Dash, bez plików cookie i bez sieci. Obiekt `dashModule` zawiera `name`, `version`, `state`, `settings` i `data` (wartości z `data.server`).

## Limity

Przebieg kończy się po 10 000 kroków lub 100 ms (czekanie się nie liczy). Po 20 błędach w ciągu minuty Dash wyłącza moduł i pokazuje przyczynę.
