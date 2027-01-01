# Creare moduli per Dash

Un modulo è un file JSON. Non contiene codice di programma: combini passaggi già pronti e Dash li esegue. Lo stesso file funziona su Paper, NeoForge e Fabric.

1. In Dash, apri **Moduli** e scarica il file di esempio.
2. Modificalo con qualsiasi editor di testo.
3. Aggiungilo in **I tuoi moduli**. Dash controlla il file e ti dice cosa non va e dove.
4. Premi **Prima provalo da solo** e inserisci il tuo nome giocatore. Solo tu noti il modulo, usa dati separati e i comandi della console vengono solo scritti nel registro. Quando funziona, premi **Attiva per tutti**.

Per cambiare un modulo, aggiungi di nuovo il nuovo file. Impostazioni e dati restano.

Non devi scrivere il file tu: l'**editor avanzato** apre ogni modulo e lo mostra come schede unite da linee (**Trails**) o come blocchi. Il suo pulsante **Codice** mostra il file.

## Il file

| Chiave | Significato |
| --- | --- |
| `format` | Sempre `1`. |
| `id` | Nome breve, per esempio `lucky-coin`: a-z, 0-9 e `-`. Non cambia mai. |
| `name`, `version`, `author`, `about` | Mostrato in Dash. |
| `icon` | Un nome dei Material Symbols di Google, per esempio `redeem`. |
| `category` | `Team`, `Teleport`, `Players`, `Server`, `Fun` o `Other`. |
| `settings` | Ciò che gli amministratori possono cambiare in Dash. |
| `permissions` | Permessi aggiuntivi: `{"id": "others", "label": "Use it for others", "who": "team"}`. |
| `commands`, `events`, `timers` | Quando succede qualcosa. |
| `blocks` | I tuoi passaggi con un nome, vedi sotto. |
| `lists` | Elenchi nella pagina del modulo, con pulsanti. |
| `texts`, `languages` | Testi per i giocatori e le loro traduzioni. |
| `page` | Facoltativo: la tua pagina HTML. |
| `share` | `true`: gli amministratori possono mantenere `data.player` uguale su tutti i server di un NeoDash. |

La chiave `"//"` può contenere un commento ovunque.

## Impostazioni

`{"id": "max", "type": "number", "label": "Homes per player", "help": "...", "default": 3, "min": 1, "max": 100}`

Tipi: `text` (una riga con colori e valori), `lines` (più righe), `number`, `toggle`, `choice` (con `options` e `names`), `word`, `words` (testo semplice senza valori), `commands` (comandi della console, solo per il passo `run`) e `table` (righe, con `columns`). `webhook` è l'indirizzo segreto di un canale Discord, solo per il passo `discord`. `"pick": "items"` (o `item`, `sound`, `worlds`, `group`) permette agli admin di scegliere tra immagini o nomi invece di scrivere.

## Comandi, eventi e timer

```json
{ "name": "heal", "aliases": ["h"], "about": "Fill up all hearts", "who": "team", "cooldown": "60",
  "args": [{ "name": "target", "type": "player", "optional": true }],
  "do": [{ "heal": true, "for": "either(target, player)" }] }
```

* `who`: `everyone`, `team` (operatori) o `nobody`. Gli amministratori possono cambiarlo. I plugin dei permessi possono usare `dash.module.<id>.<command>`.
* Tipi di `args`: `word`, `number`, `player`, `account` (un giocatore con soldi, online o no) e `text` per tutto ciò che segue. `suggest` è una formula con un elenco.
* `console: true` permette il comando nella console. Lì `player` è vuoto.
* `cooldown` è una formula con i secondi. Il permesso `nowait` salta l'attesa.

`{"on": "join", "do": [...]}`. Eventi e i loro valori:

| Evento | Valori |
| --- | --- |
| `start`, `stop` | Il modulo viene attivato o disattivato. |
| `join` | `event.first`. Il passaggio `message` cambia il messaggio di ingresso. |
| `quit`, `death` | `event.place`, `event.killer` e `event.text` in caso di morte. `message` cambia il messaggio. |
| `chat` | `event.message`. Usa `format` per l'aspetto o `cancel` per fermarlo. |
| `respawn` | `event.bed` |
| `teleport` | `event.from`, `event.to` |
| `bed`, `sneak` | `event.sneaking` |
| `break`, `place` | `event.block`, `event.place` |
| `click` | Un clic destro: `event.block`, `event.item`, `event.place`. |
| `attack`, `talk`, `kill` | `event.type`, `event.name`, `event.place` e `event.player` quando era un giocatore. |
| `hurt` | `event.amount`, `event.cause`, `event.type`, `event.player` |
| `eat`, `craft`, `pickup`, `drop`, `fish` | `event.item`, `event.amount` |
| `advancement` | `event.title`, `event.id` |
| `typed` | Un comando qualsiasi: `event.command`, `event.text`. Le password non vengono mai trasmesse. |
| `level`, `world` | `event.from`, `event.to` |
| `sprint`, `swim`, `glide` | `event.on` |
| `day`, `night` | Inizia il giorno o la notte. |
| `enter`, `leave` | Richiede `"area": "around(data.server.spot, 10)"`. |
| `signal` | Richiede `"name": "go"`. Il valore è `event.value`. |

`{"seconds": 10, "for": "players", "do": [...]}` viene eseguito per ogni giocatore, con `"for": "server"` una sola volta. `{"at": ["18:00"], "days": ["fri", "sat"], "do": [...]}` viene eseguito a certe ore del giorno.

Il passaggio `cancel` ferma anche `break`, `place`, `click`, `attack`, `talk`, `hurt` e `typed`. Ogni evento può avere `"when": "formula"`.

## Passaggi

Ogni passaggio può avere `"when": "formula"`. I passaggi per i giocatori agiscono sul giocatore che li ha avviati, oppure su `"for": "formula"`.

| Passaggio | Cosa fa |
| --- | --- |
| `{"tell": "text"}` | Messaggio al giocatore. |
| `{"fail": "text"}` | Messaggio, poi fine. |
| `{"broadcast": "text", "node": "use"}` | Messaggio a tutti, o solo a chi ha un permesso. |
| `{"if": "formula", "then": [...], "else": [...]}` | Una decisione. |
| `{"each": "name", "in": "list", "do": [...]}` | Ripetere per ogni valore. |
| `{"repeat": "5", "as": "i", "do": [...]}`, `{"while": "formula", "do": [...]}` | Ripetere alcune volte, o finché qualcosa è vero. `break` esce dal ciclo, `next` passa al giro successivo. |
| `{"later": "10", "do": [...]}` | Fa qualcosa più tardi, senza aspettare. |
| `{"send": "go", "with": "5"}` | Avvia tutti gli eventi `signal` con questo nome nel modulo. |
| `{"call": "name", "with": {"who": "player"}, "into": "result"}` | Esegue il tuo blocco. `answer` restituisce un valore: `{"answer": "5"}`. |
| `{"let": "name", "be": "formula"}` | Ricordare un valore per questa esecuzione. |
| `{"set": "data.player.points", "to": "5"}` | Salvare un valore. `add` (con `by`) aumenta, `remove` elimina. |
| `{"wait": "3"}`, `{"stop": true}` | Attendere alcuni secondi, o finire qui. |
| `{"command": "give {player.name} bread"}` | Comando della console. La prima parola è fissa; comandi come `op` o `stop` non sono permessi. |
| `{"run": "settings.commands"}` | Comandi della console da un'impostazione. |
| `{"teleport": "place", "who": "player", "warmup": "3", "warmupText": "...", "movedText": "..."}` | Teletrasporto a un luogo o a un giocatore. |
| `{"spread": "5000", "min": "500", "world": "'world'"}` | Teletrasporto a un luogo sicuro casuale. |
| `heal`, `feed`, `fly`, `god`, `freeze`, `vanish` | Attivare o disattivare con una formula: `{"fly": "true"}`. |
| `{"speed": "3"}`, `{"mode": "adventure"}` | Velocità da 1 a 10, modalità di gioco. |
| `{"give": "'diamond_sword 1 sharpness:2 name:My_Sword'"}` | Un oggetto o un elenco. |
| `{"effect": "minecraft:speed", "seconds": "30", "level": "2"}` | Effetto di pozione. |
| `{"title": "text", "subtitle": "text", "seconds": "3"}`, `{"actionbar": "text"}` | Testo sullo schermo. |
| `{"sound": "entity.player.levelup", "volume": "1", "pitch": "1"}` | Suono. |
| `{"bossbar": "text", "color": "red", "progress": "50"}`, `{"bossbar": false}` | Barra in alto. |
| `{"particle": "heart", "at": "player.place", "count": "10", "spread": "0.5", "motion": "0"}` | Particelle. |
| `{"sidebar": "title", "lines": "settings.lines", "animation": "wave"}`, `{"sidebar": false}` | Riquadro a destra. Il titolo può muoversi: `wave`, `rainbow`, `blink` o `type`. |
| `{"tablist": "text above", "footer": "text below"}`, `{"tabname": "text"}` | Elenco dei giocatori. |
| `{"nametag": "&6[VIP] ", "suffix": "text", "order": "10"}`, `{"nametag": false}` | Testo intorno al nome, sopra la testa e nell'elenco dei giocatori. Un `order` più basso sta più in alto nell'elenco. |
| `{"nick": "&dFoxy"}`, `{"nick": false}` | Mostra il giocatore agli altri con un altro nome. |
| `{"skin": "Notch", "else": [...]}`, `{"skin": false}` | Skin di un account Minecraft, oppure una propria con `value` e `signature`. Se l'account non esiste, viene eseguito `else`. |
| `{"rank": "vip", "days": "30"}`, `{"unrank": "vip"}` | Dà o toglie un rango del modulo **Ranks**. Un giocatore può dare solo ranghi sotto il proprio. |
| `{"dash": "maintenance on"}` | Qualcosa in Dash: `maintenance`, `restart`, `backup`, `announce`, `switch`, `kick` o `ticket`. Il giocatore ha bisogno di un account Dash collegato che possa farlo. |
| `{"open": "workbench"}` | Anche `enderchest` e `trash`. |
| `{"menu": "title", "items": [{"item": "'diamond'", "name": "text", "lore": "text", "do": [...]}]}` | Un menu su cui cliccare. Un pulsante può avere anche `"each": "row", "in": "settings.goods"` (un pulsante per voce), `"slot": "5"`, `"when"` e `"close": true`. `click` è left, right o shift. |
| `{"earn": "100"}`, `{"charge": "50", "else": [...]}` | Soldi. Quando non bastano, viene eseguito `else` e l'esecuzione termina. |
| `{"take": "'diamond 3'", "else": [...]}` | Prende oggetti, nello stesso modo. |
| `{"perform": "spawn"}` | Il giocatore esegue un comando, con i propri permessi. |
| `{"health": "20"}`, `{"food": "20"}`, `{"levels": "5"}`, `{"xp": "50"}` | Impostare cuori, fame e livello, dare esperienza. |
| `{"hurt": "4"}`, `{"burn": "3"}`, `{"push": "1", "forward": "0.5"}` | Ferire, far bruciare per alcuni secondi, lanciare in alto e in avanti. |
| `{"equip": "'iron_helmet'", "slot": "'head'"}`, `{"clearitems": true}` | Indossare un oggetto, svuotare l'inventario. |
| `{"respawnpoint": "player.place"}` | Dove rinasce il giocatore. |
| `{"block": "stone", "at": "place"}`, `{"fill": "glass", "from": "place", "to": "place"}` | Modificare blocchi, fino a 20.000 alla volta. |
| `{"summon": "zombie", "at": "place", "count": "3", "name": "text"}`, `{"drop": "'diamond 3'", "at": "place"}` | Creare creature, lasciar cadere oggetti. |
| `{"explode": "2", "at": "place", "breaks": "false"}`, `{"lightning": "place", "harm": "false"}` | Esplosione e fulmine. |
| `{"weather": "rain"}`, `{"clock": "18:00"}` | Meteo (sereno, pioggia, temporale) e ora del gioco. |
| `{"discord": "text", "to": "settings.channel", "name": "text"}` | Messaggio a un canale Discord. |
| `{"kick": "text"}`, `{"skipnight": true}`, `{"log": "text"}` | Espellere, saltare la notte, scrivere nel registro del modulo. |

## Testi e formule

I testi possono contenere colori (`&a`, `&#ff8800`), valori (`{player.name}`) e link: `[[Click me|/spawn]]`. Scrivi `{{` per una parentesi graffa. Ciò che scrivono i giocatori viene sempre inserito come testo semplice. Un testo o una riga che inizia con `{?player.op}` compare solo finché questa formula è vera.

Le formule conoscono `+ - * / %`, `== != < <= > >=`, `&& || !`, `a ? b : c`, `'text'`, `[lists]`, `a.b` e `a[b]`.

| Nome | Contiene |
| --- | --- |
| `player` | `name id world x y z place health maxhealth food level ping mode op flying canfly sneaking sleeping vanished frozen god idle playtime kills deaths money balance biome item itemname itemamount offhand below target targetplace sprinting swimming gliding burning wet ground riding exp freeslots mobkills rank rankid ranks rankplace prefix suffix role team teamtag nick nickname realname` |
| `settings`, `texts` | Le tue impostazioni e i tuoi testi. |
| `data.player`, `data.server`, `data.all` | Valori salvati: del giocatore, del server e di tutti (righe con `id`, `name` e `data`). |
| `session.player`, `session.server` | Valori fino a quando il giocatore esce o il modulo si ferma. |
| `server` | `online max tps world worlds time night weather bank` |

Funzioni: `count has keys values entries first last join split where sort top nested pick plus lower upper trim contains starts ends replace slice round floor min max abs number text random time now date either id distance place color plain online player can dataof sessionof inventory money price richest command known ranks hasrank mayrank`

Numeri e testi: `ceil sqrt power sin cos sum average commas short bar times title isnumber`. Elenchi: `range reverse shuffle unique without find part map luck`. Luoghi: `offset ahead center area around inside block biome surface mobs near`. Oggetti: `carries`.

Esempi: `where(online(), 'sleeping')`, `can(player, 'others')`, `dataof(target).points`, `time(90)` dà `1m 30s`, `top(data.all, 'data.points', 10)`, `inside(player, around(data.server.spot, 20))`, `luck(settings.prizes, 'luck')`.

## I tuoi blocchi

```json
"blocks": [{ "name": "reward", "args": ["who", "amount"], "do": [
  { "earn": "amount", "for": "who" },
  { "answer": "who.money" }] }]
```

Usalo con `{"call": "reward", "with": {"who": "player", "amount": "10"}}`. I valori che ricordi all'interno restano all'interno.

## La tua pagina

`page` è una pagina HTML completa con un aspetto proprio. Viene eseguita in un riquadro chiuso: nessun accesso a Dash, nessun cookie e nessuna rete. L'oggetto `dashModule` contiene `name`, `version`, `state`, `settings` e `data` (i valori in `data.server`).

## Limiti

Un'esecuzione termina dopo 10.000 passaggi o 100 ms (l'attesa non conta). Dopo 20 errori in un minuto Dash disattiva il modulo e mostra il motivo.
