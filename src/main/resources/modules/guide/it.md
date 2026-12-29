# Creare moduli per Dash

Un modulo è un file JSON. Non contiene codice di programma: combini passaggi già pronti e Dash li esegue. Lo stesso file funziona su Paper, NeoForge e Fabric.

1. In Dash, apri **Moduli** e scarica il file di esempio.
2. Modificalo con qualsiasi editor di testo.
3. Aggiungilo in **I tuoi moduli**. Dash controlla il file e ti dice cosa non va e dove.
4. Premi **Prima provalo da solo** e inserisci il tuo nome giocatore. Solo tu noti il modulo, usa dati separati e i comandi della console vengono solo scritti nel registro. Quando funziona, premi **Attiva per tutti**.

Per cambiare un modulo, aggiungi di nuovo il nuovo file. Impostazioni e dati restano.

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
| `lists` | Elenchi nella pagina del modulo, con pulsanti. |
| `texts`, `languages` | Testi per i giocatori e le loro traduzioni. |
| `page` | Facoltativo: la tua pagina HTML. |
| `share` | `true`: gli amministratori possono mantenere `data.player` uguale su tutti i server di un NeoDash. |

La chiave `"//"` può contenere un commento ovunque.

## Impostazioni

`{"id": "max", "type": "number", "label": "Homes per player", "help": "...", "default": 3, "min": 1, "max": 100}`

Tipi: `text` (una riga con colori e valori), `lines` (più righe), `number`, `toggle`, `choice` (con `options`), `word`, `words` (testo semplice senza valori), `commands` (comandi della console, solo per il passaggio `run`) e `table` (righe, con `columns`). `"pick": "items"` (o `item`, `sound`, `worlds`) permette agli amministratori di scegliere tra immagini o nomi invece di scrivere.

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

`{"seconds": 10, "for": "players", "do": [...]}` viene eseguito per ogni giocatore, con `"for": "server"` una sola volta.

## Passaggi

Ogni passaggio può avere `"when": "formula"`. I passaggi per i giocatori agiscono sul giocatore che li ha avviati, oppure su `"for": "formula"`.

| Passaggio | Cosa fa |
| --- | --- |
| `{"tell": "text"}` | Messaggio al giocatore. |
| `{"fail": "text"}` | Messaggio, poi fine. |
| `{"broadcast": "text", "node": "use"}` | Messaggio a tutti, o solo a chi ha un permesso. |
| `{"if": "formula", "then": [...], "else": [...]}` | Una decisione. |
| `{"each": "name", "in": "list", "do": [...]}` | Ripetere per ogni valore. |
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
| `{"sidebar": "title", "lines": "settings.lines"}`, `{"sidebar": false}` | Tabellone a destra. |
| `{"tablist": "text above", "footer": "text below"}`, `{"tabname": "text"}` | Elenco dei giocatori. |
| `{"open": "workbench"}` | Anche `enderchest` e `trash`. |
| `{"menu": "title", "items": [{"item": "'diamond'", "name": "text", "lore": "text", "do": [...]}]}` | Un menu su cui cliccare. Un pulsante può avere anche `"each": "row", "in": "settings.goods"` (un pulsante per voce), `"slot": "5"`, `"when"` e `"close": true`. `click` è left, right o shift. |
| `{"earn": "100"}`, `{"charge": "50", "else": [...]}` | Soldi. Quando non bastano, viene eseguito `else` e l'esecuzione termina. |
| `{"take": "'diamond 3'", "else": [...]}` | Prende oggetti, nello stesso modo. |
| `{"perform": "spawn"}` | Il giocatore esegue un comando, con i propri permessi. |
| `{"kick": "text"}`, `{"skipnight": true}`, `{"log": "text"}` | Espellere, saltare la notte, scrivere nel registro del modulo. |

## Testi e formule

I testi possono contenere colori (`&a`, `&#ff8800`), valori (`{player.name}`) e link: `[[Click me|/spawn]]`. Scrivi `{{` per una parentesi graffa. Ciò che scrivono i giocatori viene sempre inserito come testo semplice.

Le formule conoscono `+ - * / %`, `== != < <= > >=`, `&& || !`, `a ? b : c`, `'text'`, `[lists]`, `a.b` e `a[b]`.

| Nome | Contiene |
| --- | --- |
| `player` | `name id world x y z place health maxhealth food level ping mode op flying canfly sneaking sleeping vanished frozen god idle playtime kills deaths money balance` |
| `settings`, `texts` | Le tue impostazioni e i tuoi testi. |
| `data.player`, `data.server`, `data.all` | Valori salvati: del giocatore, del server e di tutti (righe con `id`, `name` e `data`). |
| `session.player`, `session.server` | Valori fino a quando il giocatore esce o il modulo si ferma. |
| `server` | `online max tps world worlds time night bank` |

Funzioni: `count has keys values entries first last join split where sort top nested pick plus lower upper trim contains starts ends replace slice round floor min max abs number text random time now date either id distance place color plain online player can dataof sessionof inventory money price richest command`

Esempi: `where(online(), 'sleeping')`, `can(player, 'others')`, `dataof(target).points`, `time(90)` dà `1m 30s`, `top(data.all, 'data.points', 10)`.

## La tua pagina

`page` è una pagina HTML completa con un aspetto proprio. Viene eseguita in un riquadro chiuso: nessun accesso a Dash, nessun cookie e nessuna rete. L'oggetto `dashModule` contiene `name`, `version`, `state`, `settings` e `data` (i valori in `data.server`).

## Limiti

Un'esecuzione termina dopo 10.000 passaggi o 100 ms (l'attesa non conta). Dopo 20 errori in un minuto Dash disattiva il modulo e mostra il motivo.
