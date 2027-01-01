# Dash-modules bouwen

Een module is één JSON-bestand. Er zit geen programmacode in: je zet kant-en-klare stappen bij elkaar en Dash voert ze uit. Hetzelfde bestand werkt op Paper, NeoForge en Fabric.

1. Open in Dash **Modules** en download het voorbeeldbestand.
2. Pas het aan met een willekeurige teksteditor.
3. Voeg het toe onder **Je eigen modules**. Dash controleert het bestand en vertelt je wat er mis is en waar.
4. Druk op **Eerst alleen uitproberen** en voer je eigen spelersnaam in. Alleen jij merkt de module, hij gebruikt aparte gegevens en consolecommando's worden alleen in het logboek geschreven. Werkt alles, druk dan op **Voor iedereen aanzetten**.

Voeg het nieuwe bestand opnieuw toe om een module te wijzigen. Instellingen en gegevens blijven.

Je hoeft het bestand niet zelf te schrijven: de **geavanceerde bouwer** opent elke module en toont hem als kaarten met lijnen (**Trails**) of als blokken. De knop **Code** toont het bestand.

## Het bestand

| Sleutel | Betekenis |
| --- | --- |
| `format` | Altijd `1`. |
| `id` | Korte naam, bijvoorbeeld `lucky-coin`: a-z, 0-9 en `-`. Hij verandert nooit. |
| `name`, `version`, `author`, `about` | Wordt in Dash getoond. |
| `icon` | Een naam uit Material Symbols van Google, bijvoorbeeld `redeem`. |
| `category` | `Team`, `Teleport`, `Players`, `Server`, `Fun` of `Other`. |
| `settings` | Wat beheerders in Dash kunnen wijzigen. |
| `permissions` | Extra rechten: `{"id": "others", "label": "Use it for others", "who": "team"}`. |
| `commands`, `events`, `timers` | Wanneer er iets gebeurt. |
| `blocks` | Je eigen stappen met een naam, zie hieronder. |
| `lists` | Lijsten op de pagina van de module, met knoppen. |
| `texts`, `languages` | Teksten voor spelers en hun vertalingen. |
| `page` | Optioneel: je eigen HTML-pagina. |
| `share` | `true`: admins kunnen `data.player` op alle servers van één NeoDash gelijk houden. |

De sleutel `"//"` kan overal een opmerking bevatten.

## Instellingen

`{"id": "max", "type": "number", "label": "Homes per player", "help": "...", "default": 3, "min": 1, "max": 100}`

Soorten: `text` (één regel met kleuren en waarden), `lines` (meerdere), `number`, `toggle`, `choice` (met `options` en `names`), `word`, `words` (gewone tekst zonder waarden), `commands` (consolecommando's, alleen voor de stap `run`) en `table` (rijen, met `columns`). `webhook` is het geheime adres van een Discord-kanaal, alleen voor de stap `discord`. Met `"pick": "items"` (of `item`, `sound`, `worlds`, `group`) kiezen admins uit plaatjes of namen in plaats van te typen.

## Commando's, gebeurtenissen en timers

```json
{ "name": "heal", "aliases": ["h"], "about": "Fill up all hearts", "who": "team", "cooldown": "60",
  "args": [{ "name": "target", "type": "player", "optional": true }],
  "do": [{ "heal": true, "for": "either(target, player)" }] }
```

* `who`: `everyone`, `team` (operators) of `nobody`. Beheerders kunnen het wijzigen. Rechtenplugins kunnen `dash.module.<id>.<command>` gebruiken.
* Soorten van `args`: `word`, `number`, `player`, `account` (een speler met geld, online of niet) en `text` voor alles wat volgt. `suggest` is een formule met een lijst.
* `console: true` staat het commando toe in de console. Daar is `player` leeg.
* `cooldown` is een formule met seconden. Het recht `nowait` slaat het wachten over.

`{"on": "join", "do": [...]}`. Gebeurtenissen en hun waarden:

| Gebeurtenis | Waarden |
| --- | --- |
| `start`, `stop` | De module wordt in- of uitgeschakeld. |
| `join` | `event.first`. De stap `message` wijzigt het bericht bij binnenkomst. |
| `quit`, `death` | `event.place`, `event.killer` en `event.text` bij een dood. `message` wijzigt het bericht. |
| `chat` | `event.message`. Gebruik `format` voor het uiterlijk of `cancel` om het te stoppen. |
| `respawn` | `event.bed` |
| `teleport` | `event.from`, `event.to` |
| `bed`, `sneak` | `event.sneaking` |
| `break`, `place` | `event.block`, `event.place` |
| `click` | Een rechtsklik: `event.block`, `event.item`, `event.place`. |
| `attack`, `talk`, `kill` | `event.type`, `event.name`, `event.place`, en `event.player` als het een speler was. |
| `hurt` | `event.amount`, `event.cause`, `event.type`, `event.player` |
| `eat`, `craft`, `pickup`, `drop`, `fish` | `event.item`, `event.amount` |
| `advancement` | `event.title`, `event.id` |
| `typed` | Elk commando: `event.command`, `event.text`. Wachtwoorden worden nooit doorgegeven. |
| `level`, `world` | `event.from`, `event.to` |
| `sprint`, `swim`, `glide` | `event.on` |
| `day`, `night` | De dag of de nacht begint. |
| `enter`, `leave` | Heeft `"area": "around(data.server.spot, 10)"` nodig. |
| `signal` | Heeft `"name": "go"` nodig. De waarde is `event.value`. |

`{"seconds": 10, "for": "players", "do": [...]}` draait voor elke speler, met `"for": "server"` één keer. `{"at": ["18:00"], "days": ["fri", "sat"], "do": [...]}` draait op tijdstippen.

De stap `cancel` stopt ook `break`, `place`, `click`, `attack`, `talk`, `hurt` en `typed`. Elke gebeurtenis kan `"when": "formula"` hebben.

## Stappen

Elke stap kan `"when": "formula"` hebben. Stappen voor spelers werken op de speler die ze startte, of op `"for": "formula"`.

| Stap | Wat hij doet |
| --- | --- |
| `{"tell": "text"}` | Bericht aan de speler. |
| `{"fail": "text"}` | Bericht, daarna het einde. |
| `{"broadcast": "text", "node": "use"}` | Bericht aan iedereen, of alleen aan wie een recht heeft. |
| `{"if": "formula", "then": [...], "else": [...]}` | Een beslissing. |
| `{"each": "name", "in": "list", "do": [...]}` | Herhalen voor elke waarde. |
| `{"repeat": "5", "as": "i", "do": [...]}`, `{"while": "formula", "do": [...]}` | Een paar keer herhalen, of zolang iets waar is. `break` verlaat de lus, `next` gaat door met de volgende ronde. |
| `{"later": "10", "do": [...]}` | Doet iets later, zonder erop te wachten. |
| `{"send": "go", "with": "5"}` | Start alle `signal`-gebeurtenissen met deze naam in de module. |
| `{"call": "name", "with": {"who": "player"}, "into": "result"}` | Voert je eigen blok uit. `answer` geeft een waarde terug: `{"answer": "5"}`. |
| `{"let": "name", "be": "formula"}` | Een waarde onthouden voor deze uitvoering. |
| `{"set": "data.player.points", "to": "5"}` | Een waarde opslaan. `add` (met `by`) telt op, `remove` verwijdert. |
| `{"wait": "3"}`, `{"stop": true}` | Een paar seconden wachten, of hier stoppen. |
| `{"command": "give {player.name} bread"}` | Consolecommando. Het eerste woord staat vast; commando's zoals `op` of `stop` zijn niet toegestaan. |
| `{"run": "settings.commands"}` | Consolecommando's uit een instelling. |
| `{"teleport": "place", "who": "player", "warmup": "3", "warmupText": "...", "movedText": "..."}` | Teleporteren naar een plek of een speler. |
| `{"spread": "5000", "min": "500", "world": "'world'"}` | Teleporteren naar een willekeurige veilige plek. |
| `heal`, `feed`, `fly`, `god`, `freeze`, `vanish` | Aan of uit met een formule: `{"fly": "true"}`. |
| `{"speed": "3"}`, `{"mode": "adventure"}` | Snelheid van 1 tot 10, spelmodus. |
| `{"give": "'diamond_sword 1 sharpness:2 name:My_Sword'"}` | Eén voorwerp of een lijst. |
| `{"effect": "minecraft:speed", "seconds": "30", "level": "2"}` | Drankeffect. |
| `{"title": "text", "subtitle": "text", "seconds": "3"}`, `{"actionbar": "text"}` | Tekst op het scherm. |
| `{"sound": "entity.player.levelup", "volume": "1", "pitch": "1"}` | Geluid. |
| `{"bossbar": "text", "color": "red", "progress": "50"}`, `{"bossbar": false}` | Balk bovenaan. |
| `{"particle": "heart", "at": "player.place", "count": "10", "spread": "0.5", "motion": "0"}` | Deeltjes. |
| `{"sidebar": "title", "lines": "settings.lines", "animation": "wave"}`, `{"sidebar": false}` | Bord aan de rechterkant. De titel kan bewegen: `wave`, `rainbow`, `blink` of `type`. |
| `{"tablist": "text above", "footer": "text below"}`, `{"tabname": "text"}` | Spelerslijst. |
| `{"nametag": "&6[VIP] ", "suffix": "text", "order": "10"}`, `{"nametag": false}` | Tekst rond de naam, boven het hoofd en in de spelerslijst. Een lagere `order` staat hoger in de lijst. |
| `{"nick": "&dFoxy"}`, `{"nick": false}` | Toont de speler aan anderen met een andere naam. |
| `{"skin": "Notch", "else": [...]}`, `{"skin": false}` | Skin van een Minecraft-account, of een eigen skin met `value` en `signature`. Bestaat het account niet, dan wordt `else` uitgevoerd. |
| `{"rank": "vip", "days": "30"}`, `{"unrank": "vip"}` | Geeft een rang van de module **Ranks** of neemt die af. Een speler kan alleen rangen onder de eigen rang geven. |
| `{"dash": "maintenance on"}` | Iets in Dash: `maintenance`, `restart`, `backup`, `announce`, `switch`, `kick` of `ticket`. De speler heeft een gekoppeld Dash-account nodig dat dit mag. |
| `{"open": "workbench"}` | Ook `enderchest` en `trash`. |
| `{"menu": "title", "items": [{"item": "'diamond'", "name": "text", "lore": "text", "do": [...]}]}` | Een menu om op te klikken. Een knop kan ook `"each": "row", "in": "settings.goods"` (één knop per item), `"slot": "5"`, `"when"` en `"close": true` hebben. `click` is left, right of shift. |
| `{"earn": "100"}`, `{"charge": "50", "else": [...]}` | Geld. Is er niet genoeg, dan wordt `else` uitgevoerd en stopt de uitvoering. |
| `{"take": "'diamond 3'", "else": [...]}` | Neemt items af, op dezelfde manier. |
| `{"perform": "spawn"}` | De speler voert een commando uit, met zijn eigen rechten. |
| `{"health": "20"}`, `{"food": "20"}`, `{"levels": "5"}`, `{"xp": "50"}` | Hartjes, honger en level instellen, ervaring geven. |
| `{"hurt": "4"}`, `{"burn": "3"}`, `{"push": "1", "forward": "0.5"}` | Pijn doen, een paar seconden laten branden, omhoog en vooruit gooien. |
| `{"equip": "'iron_helmet'", "slot": "'head'"}`, `{"clearitems": true}` | Iets aantrekken, de inventaris leegmaken. |
| `{"respawnpoint": "player.place"}` | Waar de speler respawnt. |
| `{"block": "stone", "at": "place"}`, `{"fill": "glass", "from": "place", "to": "place"}` | Blokken veranderen, tot 20.000 tegelijk. |
| `{"summon": "zombie", "at": "place", "count": "3", "name": "text"}`, `{"drop": "'diamond 3'", "at": "place"}` | Wezens maken, items laten vallen. |
| `{"explode": "2", "at": "place", "breaks": "false"}`, `{"lightning": "place", "harm": "false"}` | Explosie en bliksem. |
| `{"weather": "rain"}`, `{"clock": "18:00"}` | Weer (helder, regen, onweer) en tijd in de game. |
| `{"discord": "text", "to": "settings.channel", "name": "text"}` | Bericht naar een Discord-kanaal. |
| `{"kick": "text"}`, `{"skipnight": true}`, `{"log": "text"}` | Kicken, de nacht overslaan, in het logboek van de module schrijven. |

## Teksten en formules

Teksten kunnen kleuren (`&a`, `&#ff8800`), waarden (`{player.name}`) en links bevatten: `[[Click me|/spawn]]`. Schrijf `{{` voor een accolade. Wat spelers typen, wordt altijd als gewone tekst ingevoegd. Een tekst of regel die met `{?player.op}` begint, staat er alleen zolang deze formule waar is.

Formules kennen `+ - * / %`, `== != < <= > >=`, `&& || !`, `a ? b : c`, `'text'`, `[lists]`, `a.b` en `a[b]`.

| Naam | Bevat |
| --- | --- |
| `player` | `name id world x y z place health maxhealth food level ping mode op flying canfly sneaking sleeping vanished frozen god idle playtime kills deaths money balance biome item itemname itemamount offhand below target targetplace sprinting swimming gliding burning wet ground riding exp freeslots mobkills rank rankid ranks rankplace prefix suffix role team teamtag nick nickname realname` |
| `settings`, `texts` | Je instellingen en teksten. |
| `data.player`, `data.server`, `data.all` | Opgeslagen waarden: van de speler, van de server en van iedereen (rijen met `id`, `name` en `data`). |
| `session.player`, `session.server` | Waarden tot de speler vertrekt of de module stopt. |
| `server` | `online max tps world worlds time night weather bank` |

Functies: `count has keys values entries first last join split where sort top nested pick plus lower upper trim contains starts ends replace slice round floor min max abs number text random time now date either id distance place color plain online player can dataof sessionof inventory money price richest command known ranks hasrank mayrank`

Getallen en teksten: `ceil sqrt power sin cos sum average commas short bar times title isnumber`. Lijsten: `range reverse shuffle unique without find part map luck`. Plekken: `offset ahead center area around inside block biome surface mobs near`. Items: `carries`.

Voorbeelden: `where(online(), 'sleeping')`, `can(player, 'others')`, `dataof(target).points`, `time(90)` geeft `1m 30s`, `top(data.all, 'data.points', 10)`, `inside(player, around(data.server.spot, 20))`, `luck(settings.prizes, 'luck')`.

## Je eigen blokken

```json
"blocks": [{ "name": "reward", "args": ["who", "amount"], "do": [
  { "earn": "amount", "for": "who" },
  { "answer": "who.money" }] }]
```

Gebruik het met `{"call": "reward", "with": {"who": "player", "amount": "10"}}`. Waarden die je erbinnen onthoudt, blijven erbinnen.

## Je eigen pagina

`page` is een volledige HTML-pagina met een eigen uiterlijk. Hij draait in een afgesloten frame: geen toegang tot Dash, geen cookies en geen netwerk. Het object `dashModule` bevat `name`, `version`, `state`, `settings` en `data` (de waarden in `data.server`).

## Grenzen

Een uitvoering eindigt na 10.000 stappen of 100 ms (wachten telt niet mee). Na 20 fouten in een minuut schakelt Dash de module uit en toont waarom.
