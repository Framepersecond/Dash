# Criar módulos do Dash

Um módulo é um arquivo JSON. Ele não tem código de programa: você combina passos prontos e o Dash os executa. O mesmo arquivo funciona no Paper, NeoForge e Fabric.

1. No Dash, abra **Módulos** e baixe o arquivo de exemplo.
2. Altere-o com qualquer editor de texto.
3. Adicione-o em **Seus próprios módulos**. O Dash verifica o arquivo e diz o que está errado e onde.
4. Pressione **Testar sozinho primeiro** e digite seu próprio nome de jogador. Só você nota o módulo, ele usa dados separados e os comandos do console são apenas escritos no registro. Quando funcionar, pressione **Ativar para todos**.

Para alterar um módulo, adicione o novo arquivo outra vez. As configurações e os dados permanecem.

Você não precisa escrever o arquivo por conta própria: o **construtor avançado** abre qualquer módulo e o mostra como cartões ligados por linhas (**Trails**) ou como blocos. O botão **Código** dele mostra o arquivo.

## O arquivo

| Chave | Significado |
| --- | --- |
| `format` | Sempre `1`. |
| `id` | Nome curto, por exemplo `lucky-coin`: a-z, 0-9 e `-`. Ele nunca muda. |
| `name`, `version`, `author`, `about` | Mostrado no Dash. |
| `icon` | Um nome dos Material Symbols do Google, por exemplo `redeem`. |
| `category` | `Team`, `Teleport`, `Players`, `Server`, `Fun` ou `Other`. |
| `settings` | O que os administradores podem alterar no Dash. |
| `permissions` | Permissões extras: `{"id": "others", "label": "Use it for others", "who": "team"}`. |
| `commands`, `events`, `timers` | Quando algo acontece. |
| `blocks` | Seus próprios passos com um nome, veja abaixo. |
| `lists` | Listas na página do módulo, com botões. |
| `texts`, `languages` | Textos para os jogadores e suas traduções. |
| `page` | Opcional: sua própria página HTML. |
| `share` | `true`: os admins podem manter `data.player` igual em todos os servidores de um mesmo NeoDash. |

A chave `"//"` pode conter um comentário em qualquer lugar.

## Configurações

`{"id": "max", "type": "number", "label": "Homes per player", "help": "...", "default": 3, "min": 1, "max": 100}`

Tipos: `text` (uma linha com cores e valores), `lines` (várias), `number`, `toggle`, `choice` (com `options` e `names`), `word`, `words` (texto simples sem valores), `commands` (comandos do console, só para o passo `run`) e `table` (linhas, com `columns`). `webhook` é o endereço secreto de um canal do Discord, só para o passo `discord`. `"pick": "items"` (ou `item`, `sound`, `worlds`, `group`) permite que os administradores escolham entre imagens ou nomes em vez de digitar.

## Comandos, eventos e temporizadores

```json
{ "name": "heal", "aliases": ["h"], "about": "Fill up all hearts", "who": "team", "cooldown": "60",
  "args": [{ "name": "target", "type": "player", "optional": true }],
  "do": [{ "heal": true, "for": "either(target, player)" }] }
```

* `who`: `everyone`, `team` (operadores) ou `nobody`. Os administradores podem alterar. Plugins de permissões podem usar `dash.module.<id>.<command>`.
* Tipos de `args`: `word`, `number`, `player`, `account` (um jogador com dinheiro, online ou não) e `text` para tudo o que vem depois. `suggest` é uma fórmula com uma lista.
* `console: true` permite o comando no console. Lá, `player` fica vazio.
* `cooldown` é uma fórmula com segundos. A permissão `nowait` pula a espera.

`{"on": "join", "do": [...]}`. Eventos e seus valores:

| Evento | Valores |
| --- | --- |
| `start`, `stop` | O módulo é ligado ou desligado. |
| `join` | `event.first`. O passo `message` altera a mensagem de entrada. |
| `quit`, `death` | `event.place`, `event.killer` e `event.text` em uma morte. `message` altera a mensagem. |
| `chat` | `event.message`. Use `format` para a aparência ou `cancel` para impedi-la. |
| `respawn` | `event.bed` |
| `teleport` | `event.from`, `event.to` |
| `bed`, `sneak` | `event.sneaking` |
| `break`, `place` | `event.block`, `event.place` |
| `click` | Um clique com o botão direito: `event.block`, `event.item`, `event.place`. |
| `attack`, `talk`, `kill` | `event.type`, `event.name`, `event.place` e `event.player` quando foi um jogador. |
| `hurt` | `event.amount`, `event.cause`, `event.type`, `event.player` |
| `eat`, `craft`, `pickup`, `drop`, `fish` | `event.item`, `event.amount` |
| `advancement` | `event.title`, `event.id` |
| `typed` | Qualquer comando: `event.command`, `event.text`. Senhas nunca são repassadas. |
| `level`, `world` | `event.from`, `event.to` |
| `sprint`, `swim`, `glide` | `event.on` |
| `day`, `night` | O dia ou a noite começa. |
| `enter`, `leave` | Precisa de `"area": "around(data.server.spot, 10)"`. |
| `signal` | Precisa de `"name": "go"`. O valor é `event.value`. |

`{"seconds": 10, "for": "players", "do": [...]}` é executado para cada jogador; com `"for": "server"`, uma única vez. `{"at": ["18:00"], "days": ["fri", "sat"], "do": [...]}` é executado em horários do dia.

O passo `cancel` também impede `break`, `place`, `click`, `attack`, `talk`, `hurt` e `typed`. Todo evento pode ter `"when": "formula"`.

## Passos

Cada passo pode ter `"when": "formula"`. Os passos para jogadores atuam no jogador que os iniciou ou em `"for": "formula"`.

| Passo | O que faz |
| --- | --- |
| `{"tell": "text"}` | Mensagem ao jogador. |
| `{"fail": "text"}` | Mensagem e depois o fim. |
| `{"broadcast": "text", "node": "use"}` | Mensagem a todos ou só a quem tem uma permissão. |
| `{"if": "formula", "then": [...], "else": [...]}` | Uma decisão. |
| `{"each": "name", "in": "list", "do": [...]}` | Repetir para cada valor. |
| `{"repeat": "5", "as": "i", "do": [...]}`, `{"while": "formula", "do": [...]}` | Repetir algumas vezes, ou enquanto algo for verdade. `break` sai da repetição, `next` vai para a próxima volta. |
| `{"later": "10", "do": [...]}` | Faz algo mais tarde, sem esperar por isso. |
| `{"send": "go", "with": "5"}` | Inicia todos os eventos `signal` com este nome no módulo. |
| `{"call": "name", "with": {"who": "player"}, "into": "result"}` | Executa seu próprio bloco. `answer` devolve um valor: `{"answer": "5"}`. |
| `{"let": "name", "be": "formula"}` | Lembrar um valor durante esta execução. |
| `{"set": "data.player.points", "to": "5"}` | Salvar um valor. `add` (com `by`) soma, `remove` apaga. |
| `{"wait": "3"}`, `{"stop": true}` | Esperar alguns segundos ou terminar aqui. |
| `{"command": "give {player.name} bread"}` | Comando do console. A primeira palavra é fixa; comandos como `op` ou `stop` não são permitidos. |
| `{"run": "settings.commands"}` | Comandos do console vindos de uma configuração. |
| `{"teleport": "place", "who": "player", "warmup": "3", "warmupText": "...", "movedText": "..."}` | Teleportar para um lugar ou um jogador. |
| `{"spread": "5000", "min": "500", "world": "'world'"}` | Teleportar para um lugar seguro aleatório. |
| `heal`, `feed`, `fly`, `god`, `freeze`, `vanish` | Ligar ou desligar com uma fórmula: `{"fly": "true"}`. |
| `{"speed": "3"}`, `{"mode": "adventure"}` | Velocidade de 1 a 10, modo de jogo. |
| `{"give": "'diamond_sword 1 sharpness:2 name:My_Sword'"}` | Um item ou uma lista. |
| `{"effect": "minecraft:speed", "seconds": "30", "level": "2"}` | Efeito de poção. |
| `{"title": "text", "subtitle": "text", "seconds": "3"}`, `{"actionbar": "text"}` | Texto na tela. |
| `{"sound": "entity.player.levelup", "volume": "1", "pitch": "1"}` | Som. |
| `{"bossbar": "text", "color": "red", "progress": "50"}`, `{"bossbar": false}` | Barra no topo. |
| `{"particle": "heart", "at": "player.place", "count": "10", "spread": "0.5", "motion": "0"}` | Partículas. |
| `{"sidebar": "title", "lines": "settings.lines", "animation": "wave"}`, `{"sidebar": false}` | Quadro à direita. O título pode se mover: `wave`, `rainbow`, `blink` ou `type`. |
| `{"tablist": "text above", "footer": "text below"}`, `{"tabname": "text"}` | Lista de jogadores. |
| `{"nametag": "&6[VIP] ", "suffix": "text", "order": "10"}`, `{"nametag": false}` | Texto ao redor do nome, acima da cabeça e na lista de jogadores. Um `order` menor fica mais acima na lista. |
| `{"nick": "&dFoxy"}`, `{"nick": false}` | Mostra o jogador aos outros com outro nome. |
| `{"skin": "Notch", "else": [...]}`, `{"skin": false}` | Skin de uma conta do Minecraft, ou uma própria com `value` e `signature`. Se a conta não existir, `else` é executado. |
| `{"rank": "vip", "days": "30"}`, `{"unrank": "vip"}` | Dá ou tira um cargo do módulo **Ranks**. Um jogador só pode dar cargos abaixo do próprio. |
| `{"dash": "maintenance on"}` | Algo no Dash: `maintenance`, `restart`, `backup`, `announce`, `switch`, `kick` ou `ticket`. O jogador precisa de uma conta do Dash vinculada que possa fazer isso. |
| `{"open": "workbench"}` | Também `enderchest` e `trash`. |
| `{"menu": "title", "items": [{"item": "'diamond'", "name": "text", "lore": "text", "do": [...]}]}` | Um menu para clicar. Um botão também pode ter `"each": "row", "in": "settings.goods"` (um botão por entrada), `"slot": "5"`, `"when"` e `"close": true`. `click` é left, right ou shift. |
| `{"earn": "100"}`, `{"charge": "50", "else": [...]}` | Dinheiro. Quando não há o suficiente, `else` é executado e a execução termina. |
| `{"take": "'diamond 3'", "else": [...]}` | Tira itens, do mesmo jeito. |
| `{"perform": "spawn"}` | O jogador executa um comando, com as próprias permissões. |
| `{"health": "20"}`, `{"food": "20"}`, `{"levels": "5"}`, `{"xp": "50"}` | Definir corações, fome e nível, dar experiência. |
| `{"hurt": "4"}`, `{"burn": "3"}`, `{"push": "1", "forward": "0.5"}` | Machucar, queimar por alguns segundos, arremessar para cima e para a frente. |
| `{"equip": "'iron_helmet'", "slot": "'head'"}`, `{"clearitems": true}` | Vestir um item, esvaziar o inventário. |
| `{"respawnpoint": "player.place"}` | Onde o jogador renasce. |
| `{"block": "stone", "at": "place"}`, `{"fill": "glass", "from": "place", "to": "place"}` | Mudar blocos, até 20.000 de uma vez. |
| `{"summon": "zombie", "at": "place", "count": "3", "name": "text"}`, `{"drop": "'diamond 3'", "at": "place"}` | Criar criaturas, soltar itens. |
| `{"explode": "2", "at": "place", "breaks": "false"}`, `{"lightning": "place", "harm": "false"}` | Explosão e raio. |
| `{"weather": "rain"}`, `{"clock": "18:00"}` | Clima (limpo, chuva, tempestade) e hora do jogo. |
| `{"discord": "text", "to": "settings.channel", "name": "text"}` | Mensagem para um canal do Discord. |
| `{"kick": "text"}`, `{"skipnight": true}`, `{"log": "text"}` | Expulsar, pular a noite, escrever no registro do módulo. |

## Textos e fórmulas

Os textos podem conter cores (`&a`, `&#ff8800`), valores (`{player.name}`) e links: `[[Click me|/spawn]]`. Escreva `{{` para uma chave. O que os jogadores digitam é sempre inserido como texto simples. Um texto ou uma linha que começa com `{?player.op}` só aparece enquanto essa fórmula for verdadeira.

As fórmulas conhecem `+ - * / %`, `== != < <= > >=`, `&& || !`, `a ? b : c`, `'text'`, `[lists]`, `a.b` e `a[b]`.

| Nome | Contém |
| --- | --- |
| `player` | `name id world x y z place health maxhealth food level ping mode op flying canfly sneaking sleeping vanished frozen god idle playtime kills deaths money balance biome item itemname itemamount offhand below target targetplace sprinting swimming gliding burning wet ground riding exp freeslots mobkills rank rankid ranks rankplace prefix suffix role team teamtag nick nickname realname` |
| `settings`, `texts` | Suas configurações e textos. |
| `data.player`, `data.server`, `data.all` | Valores salvos: do jogador, do servidor e de todos (linhas com `id`, `name` e `data`). |
| `session.player`, `session.server` | Valores até o jogador sair ou o módulo parar. |
| `server` | `online max tps world worlds time night weather bank` |

Funções: `count has keys values entries first last join split where sort top nested pick plus lower upper trim contains starts ends replace slice round floor min max abs number text random time now date either id distance place color plain online player can dataof sessionof inventory money price richest command known ranks hasrank mayrank`

Números e textos: `ceil sqrt power sin cos sum average commas short bar times title isnumber`. Listas: `range reverse shuffle unique without find part map luck`. Lugares: `offset ahead center area around inside block biome surface mobs near`. Itens: `carries`.

Exemplos: `where(online(), 'sleeping')`, `can(player, 'others')`, `dataof(target).points`, `time(90)` resulta em `1m 30s`, `top(data.all, 'data.points', 10)`, `inside(player, around(data.server.spot, 20))`, `luck(settings.prizes, 'luck')`.

## Seus próprios blocos

```json
"blocks": [{ "name": "reward", "args": ["who", "amount"], "do": [
  { "earn": "amount", "for": "who" },
  { "answer": "who.money" }] }]
```

Use-o com `{"call": "reward", "with": {"who": "player", "amount": "10"}}`. Os valores que você lembra lá dentro ficam lá dentro.

## Sua própria página

`page` é uma página HTML completa com aparência própria. Ela roda em um quadro fechado: sem acesso ao Dash, sem cookies e sem rede. O objeto `dashModule` contém `name`, `version`, `state`, `settings` e `data` (os valores em `data.server`).

## Limites

Uma execução termina após 10.000 passos ou 100 ms (a espera não conta). Após 20 erros em um minuto, o Dash desliga o módulo e mostra o motivo.
