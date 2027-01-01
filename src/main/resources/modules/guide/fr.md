# Créer des modules Dash

Un module est un fichier JSON. Il ne contient aucun code de programme : vous assemblez des étapes toutes prêtes et Dash les exécute. Le même fichier fonctionne sur Paper, NeoForge et Fabric.

1. Dans Dash, ouvrez **Modules** et téléchargez le fichier d'exemple.
2. Modifiez-le avec n'importe quel éditeur de texte.
3. Ajoutez-le sous **Vos propres modules**. Dash vérifie le fichier et vous dit ce qui ne va pas et où.
4. Appuyez sur **D'abord l'essayer seul** et saisissez votre propre nom de joueur. Vous seul remarquez le module, il utilise des données séparées et les commandes de console sont seulement écrites dans le journal. Quand tout fonctionne, appuyez sur **Activer pour tout le monde**.

Pour modifier un module, ajoutez de nouveau le nouveau fichier. Les réglages et les données sont conservés.

Vous n'avez pas besoin d'écrire le fichier vous-même : l'**éditeur avancé** ouvre chaque module et l'affiche sous forme de cartes reliées par des lignes (**Trails**) ou de blocs. Son bouton **Code** montre le fichier.

## Le fichier

| Clé | Signification |
| --- | --- |
| `format` | Toujours `1`. |
| `id` | Nom court, par exemple `lucky-coin` : a-z, 0-9 et `-`. Il ne change jamais. |
| `name`, `version`, `author`, `about` | Affiché dans Dash. |
| `icon` | Un nom de Material Symbols de Google, par exemple `redeem`. |
| `category` | `Team`, `Teleport`, `Players`, `Server`, `Fun` ou `Other`. |
| `settings` | Ce que les administrateurs peuvent modifier dans Dash. |
| `permissions` | Droits supplémentaires : `{"id": "others", "label": "Use it for others", "who": "team"}`. |
| `commands`, `events`, `timers` | Quand quelque chose se passe. |
| `blocks` | Vos propres étapes avec un nom, voir ci-dessous. |
| `lists` | Listes sur la page du module, avec des boutons. |
| `texts`, `languages` | Textes pour les joueurs et leurs traductions. |
| `page` | Facultatif : votre propre page HTML. |
| `share` | `true` : les administrateurs peuvent garder `data.player` identique sur tous les serveurs d'un NeoDash. |

La clé `"//"` peut contenir un commentaire n'importe où.

## Réglages

`{"id": "max", "type": "number", "label": "Homes per player", "help": "...", "default": 3, "min": 1, "max": 100}`

Types : `text` (une ligne avec couleurs et valeurs), `lines` (plusieurs), `number`, `toggle`, `choice` (avec `options` et `names`), `word`, `words` (texte simple sans valeurs), `commands` (commandes de console, uniquement pour l'étape `run`) et `table` (lignes, avec `columns`). `webhook` est l'adresse secrète d'un salon Discord, uniquement pour l'étape `discord`. `"pick": "items"` (ou `item`, `sound`, `worlds`, `group`) permet aux administrateurs de choisir parmi des images ou des noms au lieu de taper.

## Commandes, événements et minuteries

```json
{ "name": "heal", "aliases": ["h"], "about": "Fill up all hearts", "who": "team", "cooldown": "60",
  "args": [{ "name": "target", "type": "player", "optional": true }],
  "do": [{ "heal": true, "for": "either(target, player)" }] }
```

* `who` : `everyone`, `team` (opérateurs) ou `nobody`. Les administrateurs peuvent le modifier. Les plugins de permissions peuvent utiliser `dash.module.<id>.<command>`.
* Types de `args` : `word`, `number`, `player`, `account` (un joueur avec de l'argent, connecté ou non) et `text` pour tout ce qui suit. `suggest` est une formule avec une liste.
* `console: true` autorise la commande dans la console. Là, `player` est vide.
* `cooldown` est une formule en secondes. La permission `nowait` évite l'attente.

`{"on": "join", "do": [...]}`. Événements et leurs valeurs :

| Événement | Valeurs |
| --- | --- |
| `start`, `stop` | Le module est activé ou désactivé. |
| `join` | `event.first`. L'étape `message` modifie le message d'arrivée. |
| `quit`, `death` | `event.place`, `event.killer` et `event.text` lors d'une mort. `message` modifie le message. |
| `chat` | `event.message`. Utilisez `format` pour l'apparence ou `cancel` pour l'arrêter. |
| `respawn` | `event.bed` |
| `teleport` | `event.from`, `event.to` |
| `bed`, `sneak` | `event.sneaking` |
| `break`, `place` | `event.block`, `event.place` |
| `click` | Un clic droit : `event.block`, `event.item`, `event.place`. |
| `attack`, `talk`, `kill` | `event.type`, `event.name`, `event.place`, et `event.player` quand c'était un joueur. |
| `hurt` | `event.amount`, `event.cause`, `event.type`, `event.player` |
| `eat`, `craft`, `pickup`, `drop`, `fish` | `event.item`, `event.amount` |
| `advancement` | `event.title`, `event.id` |
| `typed` | N'importe quelle commande : `event.command`, `event.text`. Les mots de passe ne sont jamais transmis. |
| `level`, `world` | `event.from`, `event.to` |
| `sprint`, `swim`, `glide` | `event.on` |
| `day`, `night` | Le jour se lève ou la nuit tombe. |
| `enter`, `leave` | Nécessite `"area": "around(data.server.spot, 10)"`. |
| `signal` | Nécessite `"name": "go"`. La valeur est `event.value`. |

`{"seconds": 10, "for": "players", "do": [...]}` s'exécute pour chaque joueur, avec `"for": "server"` une seule fois. `{"at": ["18:00"], "days": ["fri", "sat"], "do": [...]}` s'exécute à des heures de la journée.

L'étape `cancel` arrête aussi `break`, `place`, `click`, `attack`, `talk`, `hurt` et `typed`. Chaque événement peut avoir `"when": "formula"`.

## Étapes

Chaque étape peut avoir `"when": "formula"`. Les étapes pour les joueurs agissent sur le joueur qui les a lancées, ou sur `"for": "formula"`.

| Étape | Ce qu'elle fait |
| --- | --- |
| `{"tell": "text"}` | Message au joueur. |
| `{"fail": "text"}` | Message, puis fin. |
| `{"broadcast": "text", "node": "use"}` | Message à tous, ou seulement à ceux qui ont un droit. |
| `{"if": "formula", "then": [...], "else": [...]}` | Une décision. |
| `{"each": "name", "in": "list", "do": [...]}` | Répéter pour chaque valeur. |
| `{"repeat": "5", "as": "i", "do": [...]}`, `{"while": "formula", "do": [...]}` | Répéter un certain nombre de fois, ou tant que quelque chose est vrai. `break` sort de la boucle, `next` passe au tour suivant. |
| `{"later": "10", "do": [...]}` | Fait quelque chose plus tard, sans l'attendre. |
| `{"send": "go", "with": "5"}` | Lance tous les événements `signal` portant ce nom dans le module. |
| `{"call": "name", "with": {"who": "player"}, "into": "result"}` | Exécute votre propre bloc. `answer` renvoie une valeur : `{"answer": "5"}`. |
| `{"let": "name", "be": "formula"}` | Retenir une valeur pour cette exécution. |
| `{"set": "data.player.points", "to": "5"}` | Enregistrer une valeur. `add` (avec `by`) ajoute, `remove` supprime. |
| `{"wait": "3"}`, `{"stop": true}` | Attendre quelques secondes, ou terminer ici. |
| `{"command": "give {player.name} bread"}` | Commande de console. Le premier mot est fixe ; les commandes comme `op` ou `stop` ne sont pas autorisées. |
| `{"run": "settings.commands"}` | Commandes de console provenant d'un réglage. |
| `{"teleport": "place", "who": "player", "warmup": "3", "warmupText": "...", "movedText": "..."}` | Téléporter vers un lieu ou un joueur. |
| `{"spread": "5000", "min": "500", "world": "'world'"}` | Téléporter vers un lieu sûr au hasard. |
| `heal`, `feed`, `fly`, `god`, `freeze`, `vanish` | Activer ou désactiver avec une formule : `{"fly": "true"}`. |
| `{"speed": "3"}`, `{"mode": "adventure"}` | Vitesse de 1 à 10, mode de jeu. |
| `{"give": "'diamond_sword 1 sharpness:2 name:My_Sword'"}` | Un objet ou une liste. |
| `{"effect": "minecraft:speed", "seconds": "30", "level": "2"}` | Effet de potion. |
| `{"title": "text", "subtitle": "text", "seconds": "3"}`, `{"actionbar": "text"}` | Texte à l'écran. |
| `{"sound": "entity.player.levelup", "volume": "1", "pitch": "1"}` | Son. |
| `{"bossbar": "text", "color": "red", "progress": "50"}`, `{"bossbar": false}` | Barre en haut. |
| `{"particle": "heart", "at": "player.place", "count": "10", "spread": "0.5", "motion": "0"}` | Particules. |
| `{"sidebar": "title", "lines": "settings.lines", "animation": "wave"}`, `{"sidebar": false}` | Tableau à droite. Le titre peut être animé : `wave`, `rainbow`, `blink` ou `type`. |
| `{"tablist": "text above", "footer": "text below"}`, `{"tabname": "text"}` | Liste des joueurs. |
| `{"nametag": "&6[VIP] ", "suffix": "text", "order": "10"}`, `{"nametag": false}` | Texte autour du nom, au-dessus de la tête et dans la liste des joueurs. Plus `order` est petit, plus le joueur est haut dans la liste. |
| `{"nick": "&dFoxy"}`, `{"nick": false}` | Montre le joueur aux autres avec un autre nom. |
| `{"skin": "Notch", "else": [...]}`, `{"skin": false}` | Skin d'un compte Minecraft, ou un skin personnel avec `value` et `signature`. Si ce compte n'existe pas, `else` est exécuté. |
| `{"rank": "vip", "days": "30"}`, `{"unrank": "vip"}` | Donne ou retire un grade du module **Ranks**. Un joueur ne peut donner que des grades inférieurs au sien. |
| `{"dash": "maintenance on"}` | Quelque chose dans Dash : `maintenance`, `restart`, `backup`, `announce`, `switch`, `kick` ou `ticket`. Le joueur a besoin d'un compte Dash lié qui en a le droit. |
| `{"open": "workbench"}` | Aussi `enderchest` et `trash`. |
| `{"menu": "title", "items": [{"item": "'diamond'", "name": "text", "lore": "text", "do": [...]}]}` | Un menu sur lequel cliquer. Un bouton peut aussi avoir `"each": "row", "in": "settings.goods"` (un bouton par entrée), `"slot": "5"`, `"when"` et `"close": true`. `click` vaut left, right ou shift. |
| `{"earn": "100"}`, `{"charge": "50", "else": [...]}` | Argent. S'il n'y en a pas assez, `else` s'exécute et l'exécution s'arrête. |
| `{"take": "'diamond 3'", "else": [...]}` | Prend des objets, de la même façon. |
| `{"perform": "spawn"}` | Le joueur exécute une commande, avec ses propres droits. |
| `{"health": "20"}`, `{"food": "20"}`, `{"levels": "5"}`, `{"xp": "50"}` | Définir les cœurs, la faim et le niveau, donner de l'expérience. |
| `{"hurt": "4"}`, `{"burn": "3"}`, `{"push": "1", "forward": "0.5"}` | Blesser, faire brûler quelques secondes, propulser en l'air et en avant. |
| `{"equip": "'iron_helmet'", "slot": "'head'"}`, `{"clearitems": true}` | Équiper un objet, vider l'inventaire. |
| `{"respawnpoint": "player.place"}` | Lieu de réapparition du joueur. |
| `{"block": "stone", "at": "place"}`, `{"fill": "glass", "from": "place", "to": "place"}` | Modifier des blocs, jusqu'à 20 000 à la fois. |
| `{"summon": "zombie", "at": "place", "count": "3", "name": "text"}`, `{"drop": "'diamond 3'", "at": "place"}` | Créer des créatures, faire tomber des objets. |
| `{"explode": "2", "at": "place", "breaks": "false"}`, `{"lightning": "place", "harm": "false"}` | Explosion et foudre. |
| `{"weather": "rain"}`, `{"clock": "18:00"}` | Météo (beau temps, pluie, orage) et heure du jeu. |
| `{"discord": "text", "to": "settings.channel", "name": "text"}` | Message vers un salon Discord. |
| `{"kick": "text"}`, `{"skipnight": true}`, `{"log": "text"}` | Expulser, passer la nuit, écrire dans le journal du module. |

## Textes et formules

Les textes peuvent contenir des couleurs (`&a`, `&#ff8800`), des valeurs (`{player.name}`) et des liens : `[[Click me|/spawn]]`. Écrivez `{{` pour une accolade. Ce que les joueurs tapent est toujours inséré comme texte simple. Un texte ou une ligne qui commence par `{?player.op}` n'est là que tant que cette formule est vraie.

Les formules connaissent `+ - * / %`, `== != < <= > >=`, `&& || !`, `a ? b : c`, `'text'`, `[lists]`, `a.b` et `a[b]`.

| Nom | Contient |
| --- | --- |
| `player` | `name id world x y z place health maxhealth food level ping mode op flying canfly sneaking sleeping vanished frozen god idle playtime kills deaths money balance biome item itemname itemamount offhand below target targetplace sprinting swimming gliding burning wet ground riding exp freeslots mobkills rank rankid ranks rankplace prefix suffix role team teamtag nick nickname realname` |
| `settings`, `texts` | Vos réglages et vos textes. |
| `data.player`, `data.server`, `data.all` | Valeurs enregistrées : du joueur, du serveur et de tout le monde (lignes avec `id`, `name` et `data`). |
| `session.player`, `session.server` | Valeurs jusqu'au départ du joueur ou à l'arrêt du module. |
| `server` | `online max tps world worlds time night weather bank` |

Fonctions : `count has keys values entries first last join split where sort top nested pick plus lower upper trim contains starts ends replace slice round floor min max abs number text random time now date either id distance place color plain online player can dataof sessionof inventory money price richest command known ranks hasrank mayrank`

Nombres et textes : `ceil sqrt power sin cos sum average commas short bar times title isnumber`. Listes : `range reverse shuffle unique without find part map luck`. Lieux : `offset ahead center area around inside block biome surface mobs near`. Objets : `carries`.

Exemples : `where(online(), 'sleeping')`, `can(player, 'others')`, `dataof(target).points`, `time(90)` donne `1m 30s`, `top(data.all, 'data.points', 10)`, `inside(player, around(data.server.spot, 20))`, `luck(settings.prizes, 'luck')`.

## Vos propres blocs

```json
"blocks": [{ "name": "reward", "args": ["who", "amount"], "do": [
  { "earn": "amount", "for": "who" },
  { "answer": "who.money" }] }]
```

Utilisez-le avec `{"call": "reward", "with": {"who": "player", "amount": "10"}}`. Les valeurs retenues à l'intérieur restent à l'intérieur.

## Votre propre page

`page` est une page HTML complète avec sa propre apparence. Elle s'exécute dans un cadre fermé : pas d'accès à Dash, pas de cookies et pas de réseau. L'objet `dashModule` contient `name`, `version`, `state`, `settings` et `data` (les valeurs de `data.server`).

## Limites

Une exécution se termine après 10 000 étapes ou 100 ms (l'attente ne compte pas). Après 20 erreurs en une minute, Dash désactive le module et affiche la raison.
