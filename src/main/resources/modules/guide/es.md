# Crear módulos de Dash

Un módulo es un archivo JSON. No contiene código de programa: combinas pasos ya preparados y Dash los ejecuta. El mismo archivo funciona en Paper, NeoForge y Fabric.

1. En Dash, abre **Módulos** y descarga el archivo de ejemplo.
2. Cámbialo con cualquier editor de texto.
3. Añádelo en **Tus propios módulos**. Dash revisa el archivo y te dice qué está mal y dónde.
4. Pulsa **Probarlo primero a solas** y escribe tu propio nombre de jugador. Solo tú notas el módulo, usa datos separados y los comandos de consola solo se escriben en el registro. Cuando funcione, pulsa **Activar para todos**.

Para cambiar un módulo, añade el archivo nuevo otra vez. Los ajustes y los datos se conservan.

No hace falta que escribas el archivo: el **editor avanzado** abre cualquier módulo y lo muestra como tarjetas unidas por líneas (**Trails**) o como bloques. Su botón **Código** muestra el archivo.

## El archivo

| Clave | Significado |
| --- | --- |
| `format` | Siempre `1`. |
| `id` | Nombre corto, por ejemplo `lucky-coin`: a-z, 0-9 y `-`. No cambia nunca. |
| `name`, `version`, `author`, `about` | Se muestra en Dash. |
| `icon` | Un nombre de Material Symbols de Google, por ejemplo `redeem`. |
| `category` | `Team`, `Teleport`, `Players`, `Server`, `Fun` o `Other`. |
| `settings` | Lo que los administradores pueden cambiar en Dash. |
| `permissions` | Permisos adicionales: `{"id": "others", "label": "Use it for others", "who": "team"}`. |
| `commands`, `events`, `timers` | Cuándo ocurre algo. |
| `blocks` | Tus propios pasos con un nombre, ver abajo. |
| `lists` | Listas en la página del módulo, con botones. |
| `texts`, `languages` | Textos para los jugadores y sus traducciones. |
| `page` | Opcional: tu propia página HTML. |
| `share` | `true`: los administradores pueden mantener `data.player` igual en todos los servidores de un NeoDash. |

La clave `"//"` puede contener un comentario en cualquier lugar.

## Ajustes

`{"id": "max", "type": "number", "label": "Homes per player", "help": "...", "default": 3, "min": 1, "max": 100}`

Tipos: `text` (una línea con colores y valores), `lines` (varias), `number`, `toggle`, `choice` (con `options` y `names`), `word`, `words` (texto simple sin valores), `commands` (comandos de consola, solo para el paso `run`) y `table` (filas, con `columns`). `webhook` es la dirección secreta de un canal de Discord, solo para el paso `discord`. `"pick": "items"` (o `item`, `sound`, `worlds`, `group`) permite a los administradores elegir entre imágenes o nombres en vez de escribir.

## Comandos, eventos y temporizadores

```json
{ "name": "heal", "aliases": ["h"], "about": "Fill up all hearts", "who": "team", "cooldown": "60",
  "args": [{ "name": "target", "type": "player", "optional": true }],
  "do": [{ "heal": true, "for": "either(target, player)" }] }
```

* `who`: `everyone`, `team` (operadores) o `nobody`. Los administradores pueden cambiarlo. Los plugins de permisos pueden usar `dash.module.<id>.<command>`.
* Tipos de `args`: `word`, `number`, `player`, `account` (un jugador con dinero, conectado o no) y `text` para todo lo que sigue. `suggest` es una fórmula con una lista.
* `console: true` permite el comando en la consola. Allí, `player` está vacío.
* `cooldown` es una fórmula con segundos. El permiso `nowait` omite la espera.

`{"on": "join", "do": [...]}`. Eventos y sus valores:

| Evento | Valores |
| --- | --- |
| `start`, `stop` | El módulo se activa o se desactiva. |
| `join` | `event.first`. El paso `message` cambia el mensaje de entrada. |
| `quit`, `death` | `event.place`, `event.killer` y `event.text` en una muerte. `message` cambia el mensaje. |
| `chat` | `event.message`. Usa `format` para el aspecto o `cancel` para detenerlo. |
| `respawn` | `event.bed` |
| `teleport` | `event.from`, `event.to` |
| `bed`, `sneak` | `event.sneaking` |
| `break`, `place` | `event.block`, `event.place` |
| `click` | Un clic derecho: `event.block`, `event.item`, `event.place`. |
| `attack`, `talk`, `kill` | `event.type`, `event.name`, `event.place` y `event.player` cuando era un jugador. |
| `hurt` | `event.amount`, `event.cause`, `event.type`, `event.player` |
| `eat`, `craft`, `pickup`, `drop`, `fish` | `event.item`, `event.amount` |
| `advancement` | `event.title`, `event.id` |
| `typed` | Cualquier comando: `event.command`, `event.text`. Las contraseñas nunca se transmiten. |
| `level`, `world` | `event.from`, `event.to` |
| `sprint`, `swim`, `glide` | `event.on` |
| `day`, `night` | Amanece o anochece. |
| `enter`, `leave` | Necesita `"area": "around(data.server.spot, 10)"`. |
| `signal` | Necesita `"name": "go"`. El valor es `event.value`. |

`{"seconds": 10, "for": "players", "do": [...]}` se ejecuta para cada jugador; con `"for": "server"`, una sola vez. `{"at": ["18:00"], "days": ["fri", "sat"], "do": [...]}` se ejecuta a ciertas horas del día.

El paso `cancel` también detiene `break`, `place`, `click`, `attack`, `talk`, `hurt` y `typed`. Cada evento puede tener `"when": "formula"`.

## Pasos

Cada paso puede tener `"when": "formula"`. Los pasos para jugadores actúan sobre el jugador que los inició o sobre `"for": "formula"`.

| Paso | Qué hace |
| --- | --- |
| `{"tell": "text"}` | Mensaje al jugador. |
| `{"fail": "text"}` | Mensaje y luego termina. |
| `{"broadcast": "text", "node": "use"}` | Mensaje a todos o solo a quienes tienen un permiso. |
| `{"if": "formula", "then": [...], "else": [...]}` | Una decisión. |
| `{"each": "name", "in": "list", "do": [...]}` | Repetir para cada valor. |
| `{"repeat": "5", "as": "i", "do": [...]}`, `{"while": "formula", "do": [...]}` | Repetir varias veces, o mientras algo sea cierto. `break` sale del bucle, `next` pasa a la siguiente vuelta. |
| `{"later": "10", "do": [...]}` | Hace algo más tarde, sin esperar a que ocurra. |
| `{"send": "go", "with": "5"}` | Inicia todos los eventos `signal` con este nombre del módulo. |
| `{"call": "name", "with": {"who": "player"}, "into": "result"}` | Ejecuta tu propio bloque. `answer` devuelve un valor: `{"answer": "5"}`. |
| `{"let": "name", "be": "formula"}` | Recordar un valor durante esta ejecución. |
| `{"set": "data.player.points", "to": "5"}` | Guardar un valor. `add` (con `by`) suma, `remove` borra. |
| `{"wait": "3"}`, `{"stop": true}` | Esperar unos segundos o terminar aquí. |
| `{"command": "give {player.name} bread"}` | Comando de consola. La primera palabra es fija; no se permiten comandos como `op` o `stop`. |
| `{"run": "settings.commands"}` | Comandos de consola de un ajuste. |
| `{"teleport": "place", "who": "player", "warmup": "3", "warmupText": "...", "movedText": "..."}` | Teletransportar a un lugar o a un jugador. |
| `{"spread": "5000", "min": "500", "world": "'world'"}` | Teletransportar a un lugar seguro al azar. |
| `heal`, `feed`, `fly`, `god`, `freeze`, `vanish` | Activar o desactivar con una fórmula: `{"fly": "true"}`. |
| `{"speed": "3"}`, `{"mode": "adventure"}` | Velocidad de 1 a 10, modo de juego. |
| `{"give": "'diamond_sword 1 sharpness:2 name:My_Sword'"}` | Un objeto o una lista. |
| `{"effect": "minecraft:speed", "seconds": "30", "level": "2"}` | Efecto de poción. |
| `{"title": "text", "subtitle": "text", "seconds": "3"}`, `{"actionbar": "text"}` | Texto en la pantalla. |
| `{"sound": "entity.player.levelup", "volume": "1", "pitch": "1"}` | Sonido. |
| `{"bossbar": "text", "color": "red", "progress": "50"}`, `{"bossbar": false}` | Barra de arriba. |
| `{"particle": "heart", "at": "player.place", "count": "10", "spread": "0.5", "motion": "0"}` | Partículas. |
| `{"sidebar": "title", "lines": "settings.lines", "animation": "wave"}`, `{"sidebar": false}` | Panel a la derecha. El título puede moverse: `wave`, `rainbow`, `blink` o `type`. |
| `{"tablist": "text above", "footer": "text below"}`, `{"tabname": "text"}` | Lista de jugadores. |
| `{"nametag": "&6[VIP] ", "suffix": "text", "order": "10"}`, `{"nametag": false}` | Texto alrededor del nombre, sobre la cabeza y en la lista de jugadores. Un `order` más bajo está más arriba en la lista. |
| `{"nick": "&dFoxy"}`, `{"nick": false}` | Muestra el jugador a los demás con otro nombre. |
| `{"skin": "Notch", "else": [...]}`, `{"skin": false}` | Skin de una cuenta de Minecraft, o una propia con `value` y `signature`. Si no existe esa cuenta, se ejecuta `else`. |
| `{"rank": "vip", "days": "30"}`, `{"unrank": "vip"}` | Da o quita un rango del módulo **Ranks**. Un jugador solo puede dar rangos por debajo del suyo. |
| `{"dash": "maintenance on"}` | Algo en Dash: `maintenance`, `restart`, `backup`, `announce`, `switch`, `kick` o `ticket`. El jugador necesita una cuenta de Dash vinculada que pueda hacerlo. |
| `{"open": "workbench"}` | También `enderchest` y `trash`. |
| `{"menu": "title", "items": [{"item": "'diamond'", "name": "text", "lore": "text", "do": [...]}]}` | Un menú en el que hacer clic. Un botón también puede tener `"each": "row", "in": "settings.goods"` (un botón por entrada), `"slot": "5"`, `"when"` y `"close": true`. `click` es left, right o shift. |
| `{"earn": "100"}`, `{"charge": "50", "else": [...]}` | Dinero. Si no hay suficiente, se ejecuta `else` y la ejecución termina. |
| `{"take": "'diamond 3'", "else": [...]}` | Quita objetos, de la misma manera. |
| `{"perform": "spawn"}` | El jugador ejecuta un comando, con sus propios permisos. |
| `{"health": "20"}`, `{"food": "20"}`, `{"levels": "5"}`, `{"xp": "50"}` | Fijar corazones, hambre y nivel, dar experiencia. |
| `{"hurt": "4"}`, `{"burn": "3"}`, `{"push": "1", "forward": "0.5"}` | Hacer daño, hacer arder unos segundos, lanzar hacia arriba y hacia delante. |
| `{"equip": "'iron_helmet'", "slot": "'head'"}`, `{"clearitems": true}` | Ponerse un objeto, vaciar el inventario. |
| `{"respawnpoint": "player.place"}` | Dónde reaparece el jugador. |
| `{"block": "stone", "at": "place"}`, `{"fill": "glass", "from": "place", "to": "place"}` | Cambiar bloques, hasta 20.000 a la vez. |
| `{"summon": "zombie", "at": "place", "count": "3", "name": "text"}`, `{"drop": "'diamond 3'", "at": "place"}` | Crear criaturas, soltar objetos. |
| `{"explode": "2", "at": "place", "breaks": "false"}`, `{"lightning": "place", "harm": "false"}` | Explosión y rayo. |
| `{"weather": "rain"}`, `{"clock": "18:00"}` | Clima (despejado, lluvia, tormenta) y hora del juego. |
| `{"discord": "text", "to": "settings.channel", "name": "text"}` | Mensaje a un canal de Discord. |
| `{"kick": "text"}`, `{"skipnight": true}`, `{"log": "text"}` | Expulsar, saltar la noche, escribir en el registro del módulo. |

## Textos y fórmulas

Los textos pueden contener colores (`&a`, `&#ff8800`), valores (`{player.name}`) y enlaces: `[[Click me|/spawn]]`. Escribe `{{` para una llave. Lo que escriben los jugadores se inserta siempre como texto simple. Un texto o una línea que empieza por `{?player.op}` solo aparece mientras se cumple esa fórmula.

Las fórmulas conocen `+ - * / %`, `== != < <= > >=`, `&& || !`, `a ? b : c`, `'text'`, `[lists]`, `a.b` y `a[b]`.

| Nombre | Contiene |
| --- | --- |
| `player` | `name id world x y z place health maxhealth food level ping mode op flying canfly sneaking sleeping vanished frozen god idle playtime kills deaths money balance biome item itemname itemamount offhand below target targetplace sprinting swimming gliding burning wet ground riding exp freeslots mobkills rank rankid ranks rankplace prefix suffix role team teamtag nick nickname realname` |
| `settings`, `texts` | Tus ajustes y textos. |
| `data.player`, `data.server`, `data.all` | Valores guardados: del jugador, del servidor y de todos (filas con `id`, `name` y `data`). |
| `session.player`, `session.server` | Valores hasta que el jugador se va o el módulo se detiene. |
| `server` | `online max tps world worlds time night weather bank` |

Funciones: `count has keys values entries first last join split where sort top nested pick plus lower upper trim contains starts ends replace slice round floor min max abs number text random time now date either id distance place color plain online player can dataof sessionof inventory money price richest command known ranks hasrank mayrank`

Números y textos: `ceil sqrt power sin cos sum average commas short bar times title isnumber`. Listas: `range reverse shuffle unique without find part map luck`. Lugares: `offset ahead center area around inside block biome surface mobs near`. Objetos: `carries`.

Ejemplos: `where(online(), 'sleeping')`, `can(player, 'others')`, `dataof(target).points`, `time(90)` da `1m 30s`, `top(data.all, 'data.points', 10)`, `inside(player, around(data.server.spot, 20))`, `luck(settings.prizes, 'luck')`.

## Tus propios bloques

```json
"blocks": [{ "name": "reward", "args": ["who", "amount"], "do": [
  { "earn": "amount", "for": "who" },
  { "answer": "who.money" }] }]
```

Úsalo con `{"call": "reward", "with": {"who": "player", "amount": "10"}}`. Los valores que recuerdas dentro se quedan dentro.

## Tu propia página

`page` es una página HTML completa con su propio aspecto. Se ejecuta en un marco cerrado: sin acceso a Dash, sin cookies y sin red. El objeto `dashModule` contiene `name`, `version`, `state`, `settings` y `data` (los valores de `data.server`).

## Límites

Una ejecución termina tras 10.000 pasos o 100 ms (la espera no cuenta). Tras 20 errores en un minuto, Dash desactiva el módulo y muestra el motivo.
