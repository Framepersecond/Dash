# Dash modülleri yapmak

Modül, tek bir JSON dosyasıdır. İçinde program kodu yoktur: hazır adımları birleştirirsin, Dash da onları çalıştırır. Aynı dosya Paper, NeoForge ve Fabric üzerinde çalışır.

1. Dash'te **Modüller** sayfasını aç ve örnek dosyayı indir.
2. Dosyayı herhangi bir metin düzenleyiciyle değiştir.
3. **Kendi modüllerin** altında ekle. Dash dosyayı denetler, neyin nerede yanlış olduğunu söyler.
4. **Önce tek başına dene** düğmesine bas ve kendi oyuncu adını yaz. Modülü yalnızca sen fark edersin, ayrı veriler kullanır ve konsol komutları yalnızca günlüğe yazılır. Çalışıyorsa **Herkese aç** düğmesine bas.

Bir modülü değiştirmek için yeni dosyayı tekrar ekle. Ayarlar ve veriler kalır.

Dosyayı kendin yazmak zorunda değilsin: **gelişmiş oluşturucu** her modülü açar ve çizgilerle bağlı kartlar (**Trails**) ya da bloklar olarak gösterir. **Kod** düğmesi dosyayı gösterir.

## Dosya

| Anahtar | Anlamı |
| --- | --- |
| `format` | Her zaman `1`. |
| `id` | Kısa ad, örneğin `lucky-coin`: a-z, 0-9 ve `-`. Hiç değişmez. |
| `name`, `version`, `author`, `about` | Dash'te gösterilir. |
| `icon` | Google Material Symbols'tan bir ad, örneğin `redeem`. |
| `category` | `Team`, `Teleport`, `Players`, `Server`, `Fun` veya `Other`. |
| `settings` | Yöneticilerin Dash'te değiştirebildikleri. |
| `permissions` | Ek yetkiler: `{"id": "others", "label": "Use it for others", "who": "team"}`. |
| `commands`, `events`, `timers` | Bir şeyin ne zaman olacağı. |
| `blocks` | Adı olan kendi adımların, aşağıya bak. |
| `lists` | Modülün sayfasındaki düğmeli listeler. |
| `texts`, `languages` | Oyunculara gösterilen metinler ve çevirileri. |
| `page` | İsteğe bağlı: kendi HTML sayfan. |
| `share` | `true`: yöneticiler `data.player` öğesini tek bir NeoDash'teki tüm sunucularda aynı tutabilir. |

`"//"` anahtarı her yerde bir yorum içerebilir.

## Ayarlar

`{"id": "max", "type": "number", "label": "Homes per player", "help": "...", "default": 3, "min": 1, "max": 100}`

Türler: `text` (renkli ve değerli tek satır), `lines` (birkaç satır), `number`, `toggle`, `choice` (`options` ve `names` ile), `word`, `words` (değersiz düz metin), `commands` (konsol komutları, yalnızca `run` adımı için) ve `table` (tablo satırları, `columns` ile). `webhook` bir Discord kanalının gizli adresidir, yalnızca `discord` adımı için. `"pick": "items"` (veya `item`, `sound`, `worlds`, `group`) yöneticilerin yazmak yerine resimlerden veya adlardan seçmesini sağlar.

## Komutlar, olaylar ve zamanlayıcılar

```json
{ "name": "heal", "aliases": ["h"], "about": "Fill up all hearts", "who": "team", "cooldown": "60",
  "args": [{ "name": "target", "type": "player", "optional": true }],
  "do": [{ "heal": true, "for": "either(target, player)" }] }
```

* `who`: `everyone`, `team` (operatörler) veya `nobody`. Yöneticiler bunu değiştirebilir. Yetki eklentileri `dash.module.<id>.<command>` kullanabilir.
* `args` türleri: `word`, `number`, `player`, `account` (parası olan bir oyuncu, çevrimiçi olsun veya olmasın) ve sonrasında gelen her şey için `text`. `suggest`, liste içeren bir formüldür.
* `console: true`, komuta konsolda izin verir. Orada `player` boştur.
* `cooldown`, saniye veren bir formüldür. `nowait` yetkisi beklemeyi atlar.

`{"on": "join", "do": [...]}`. Olaylar ve değerleri:

| Olay | Değerler |
| --- | --- |
| `start`, `stop` | Modül açılır veya kapatılır. |
| `join` | `event.first`. `message` adımı katılma mesajını değiştirir. |
| `quit`, `death` | Ölümde `event.place`, `event.killer` ve `event.text`. `message` mesajı değiştirir. |
| `chat` | `event.message`. Görünüm için `format`, durdurmak için `cancel` kullan. |
| `respawn` | `event.bed` |
| `teleport` | `event.from`, `event.to` |
| `bed`, `sneak` | `event.sneaking` |
| `break`, `place` | `event.block`, `event.place` |
| `click` | Sağ tık: `event.block`, `event.item`, `event.place`. |
| `attack`, `talk`, `kill` | `event.type`, `event.name`, `event.place` ve oyuncuysa `event.player`. |
| `hurt` | `event.amount`, `event.cause`, `event.type`, `event.player` |
| `eat`, `craft`, `pickup`, `drop`, `fish` | `event.item`, `event.amount` |
| `advancement` | `event.title`, `event.id` |
| `typed` | Herhangi bir komut: `event.command`, `event.text`. Şifreler asla aktarılmaz. |
| `level`, `world` | `event.from`, `event.to` |
| `sprint`, `swim`, `glide` | `event.on` |
| `day`, `night` | Gün veya gece başlar. |
| `enter`, `leave` | `"area": "around(data.server.spot, 10)"` gerektirir. |
| `signal` | `"name": "go"` gerektirir. Değeri `event.value` olur. |

`{"seconds": 10, "for": "players", "do": [...]}` her oyuncu için, `"for": "server"` ile yalnızca bir kez çalışır. `{"at": ["18:00"], "days": ["fri", "sat"], "do": [...]}` günün belli saatlerinde çalışır.

`cancel` adımı `break`, `place`, `click`, `attack`, `talk`, `hurt` ve `typed` adımlarını da durdurur. Her olayda `"when": "formula"` olabilir.

## Adımlar

Her adımda `"when": "formula"` olabilir. Oyuncu adımları, onları başlatan oyuncuya veya `"for": "formula"` ile seçilene uygulanır.

| Adım | Ne yapar |
| --- | --- |
| `{"tell": "text"}` | Oyuncuya mesaj. |
| `{"fail": "text"}` | Mesaj, ardından son. |
| `{"broadcast": "text", "node": "use"}` | Herkese veya yalnızca bir yetkisi olanlara mesaj. |
| `{"if": "formula", "then": [...], "else": [...]}` | Bir karar. |
| `{"each": "name", "in": "list", "do": [...]}` | Her değer için tekrarla. |
| `{"repeat": "5", "as": "i", "do": [...]}`, `{"while": "formula", "do": [...]}` | Birkaç kez veya bir şey doğru olduğu sürece tekrarlar. `break` döngüden çıkar, `next` sonraki tura geçer. |
| `{"later": "10", "do": [...]}` | Bir şeyi beklemeden, daha sonra yapar. |
| `{"send": "go", "with": "5"}` | Modülde bu adı taşıyan tüm `signal` olaylarını başlatır. |
| `{"call": "name", "with": {"who": "player"}, "into": "result"}` | Kendi bloğunu çalıştırır. `answer` bir değer döndürür: `{"answer": "5"}`. |
| `{"let": "name", "be": "formula"}` | Bu çalıştırma boyunca bir değeri hatırla. |
| `{"set": "data.player.points", "to": "5"}` | Bir değeri kaydet. `add` (`by` ile) artırır, `remove` siler. |
| `{"wait": "3"}`, `{"stop": true}` | Birkaç saniye bekle veya burada bitir. |
| `{"command": "give {player.name} bread"}` | Konsol komutu. İlk kelime sabittir; `op` veya `stop` gibi komutlara izin verilmez. |
| `{"run": "settings.commands"}` | Bir ayardaki konsol komutları. |
| `{"teleport": "place", "who": "player", "warmup": "3", "warmupText": "...", "movedText": "..."}` | Bir yere veya oyuncuya ışınla. |
| `{"spread": "5000", "min": "500", "world": "'world'"}` | Rastgele güvenli bir yere ışınla. |
| `heal`, `feed`, `fly`, `god`, `freeze`, `vanish` | Bir formülle aç veya kapat: `{"fly": "true"}`. |
| `{"speed": "3"}`, `{"mode": "adventure"}` | 1 ile 10 arası hız, oyun modu. |
| `{"give": "'diamond_sword 1 sharpness:2 name:My_Sword'"}` | Bir eşya veya liste. |
| `{"effect": "minecraft:speed", "seconds": "30", "level": "2"}` | İksir etkisi. |
| `{"title": "text", "subtitle": "text", "seconds": "3"}`, `{"actionbar": "text"}` | Ekranda metin. |
| `{"sound": "entity.player.levelup", "volume": "1", "pitch": "1"}` | Ses. |
| `{"bossbar": "text", "color": "red", "progress": "50"}`, `{"bossbar": false}` | Üstteki çubuk. |
| `{"particle": "heart", "at": "player.place", "count": "10", "spread": "0.5", "motion": "0"}` | Parçacıklar. |
| `{"sidebar": "title", "lines": "settings.lines", "animation": "wave"}`, `{"sidebar": false}` | Sağdaki pano. Başlık hareket edebilir: `wave`, `rainbow`, `blink` veya `type`. |
| `{"tablist": "text above", "footer": "text below"}`, `{"tabname": "text"}` | Oyuncu listesi. |
| `{"nametag": "&6[VIP] ", "suffix": "text", "order": "10"}`, `{"nametag": false}` | Adın çevresinde, başın üstünde ve oyuncu listesinde metin. Daha düşük `order` listede daha yukarıdadır. |
| `{"nick": "&dFoxy"}`, `{"nick": false}` | Oyuncuyu diğerlerine başka bir adla gösterir. |
| `{"skin": "Notch", "else": [...]}`, `{"skin": false}` | Bir Minecraft hesabının görünümü veya `value` ve `signature` ile özel bir görünüm. Böyle bir hesap yoksa `else` çalışır. |
| `{"rank": "vip", "days": "30"}`, `{"unrank": "vip"}` | **Ranks** modülünden bir rütbe verir veya alır. Bir oyuncu yalnızca kendi rütbesinin altındaki rütbeleri verebilir. |
| `{"dash": "maintenance on"}` | Dash'te bir şey: `maintenance`, `restart`, `backup`, `announce`, `switch`, `kick` veya `ticket`. Oyuncunun buna yetkisi olan bağlı bir Dash hesabı olmalıdır. |
| `{"open": "workbench"}` | Ayrıca `enderchest` ve `trash`. |
| `{"menu": "title", "items": [{"item": "'diamond'", "name": "text", "lore": "text", "do": [...]}]}` | Tıklanabilir bir menü. Bir düğmede ayrıca `"each": "row", "in": "settings.goods"` (her giriş için bir düğme), `"slot": "5"`, `"when"` ve `"close": true` olabilir. `click`; left, right veya shift değeridir. |
| `{"earn": "100"}`, `{"charge": "50", "else": [...]}` | Para. Yeterli değilse `else` çalışır ve çalıştırma biter. |
| `{"take": "'diamond 3'", "else": [...]}` | Aynı şekilde eşya alır. |
| `{"perform": "spawn"}` | Oyuncu, kendi yetkileriyle bir komut çalıştırır. |
| `{"health": "20"}`, `{"food": "20"}`, `{"levels": "5"}`, `{"xp": "50"}` | Kalpleri, açlığı ve seviyeyi ayarla, tecrübe ver. |
| `{"hurt": "4"}`, `{"burn": "3"}`, `{"push": "1", "forward": "0.5"}` | Hasar ver, birkaç saniye yak, yukarı ve ileri fırlat. |
| `{"equip": "'iron_helmet'", "slot": "'head'"}`, `{"clearitems": true}` | Bir şey giydir, envanteri boşalt. |
| `{"respawnpoint": "player.place"}` | Oyuncunun yeniden doğduğu yer. |
| `{"block": "stone", "at": "place"}`, `{"fill": "glass", "from": "place", "to": "place"}` | Blokları değiştir, tek seferde en fazla 20.000. |
| `{"summon": "zombie", "at": "place", "count": "3", "name": "text"}`, `{"drop": "'diamond 3'", "at": "place"}` | Yaratık oluştur, eşya bırak. |
| `{"explode": "2", "at": "place", "breaks": "false"}`, `{"lightning": "place", "harm": "false"}` | Patlama ve yıldırım. |
| `{"weather": "rain"}`, `{"clock": "18:00"}` | Hava durumu (açık, yağmur, fırtına) ve oyundaki saat. |
| `{"discord": "text", "to": "settings.channel", "name": "text"}` | Bir Discord kanalına mesaj. |
| `{"kick": "text"}`, `{"skipnight": true}`, `{"log": "text"}` | Oyuncuyu at, geceyi atla, modülün günlüğüne yaz. |

## Metinler ve formüller

Metinler renkler (`&a`, `&#ff8800`), değerler (`{player.name}`) ve bağlantılar içerebilir: `[[Click me|/spawn]]`. Süslü parantez için `{{` yaz. Oyuncuların yazdıkları her zaman düz metin olarak eklenir. `{?player.op}` ile başlayan bir metin veya satır yalnızca bu formül doğruyken görünür.

Formüllerde `+ - * / %`, `== != < <= > >=`, `&& || !`, `a ? b : c`, `'text'`, `[lists]`, `a.b` ve `a[b]` kullanılabilir.

| Ad | İçeriği |
| --- | --- |
| `player` | `name id world x y z place health maxhealth food level ping mode op flying canfly sneaking sleeping vanished frozen god idle playtime kills deaths money balance biome item itemname itemamount offhand below target targetplace sprinting swimming gliding burning wet ground riding exp freeslots mobkills rank rankid ranks rankplace prefix suffix role team teamtag nick nickname realname` |
| `settings`, `texts` | Ayarların ve metinlerin. |
| `data.player`, `data.server`, `data.all` | Kayıtlı değerler: oyuncunun, sunucunun ve herkesin (`id`, `name` ve `data` içeren satırlar). |
| `session.player`, `session.server` | Oyuncu çıkana veya modül durana kadar geçerli değerler. |
| `server` | `online max tps world worlds time night weather bank` |

İşlevler: `count has keys values entries first last join split where sort top nested pick plus lower upper trim contains starts ends replace slice round floor min max abs number text random time now date either id distance place color plain online player can dataof sessionof inventory money price richest command known ranks hasrank mayrank`

Sayılar ve metinler: `ceil sqrt power sin cos sum average commas short bar times title isnumber`. Listeler: `range reverse shuffle unique without find part map luck`. Yerler: `offset ahead center area around inside block biome surface mobs near`. Eşyalar: `carries`.

Örnekler: `where(online(), 'sleeping')`, `can(player, 'others')`, `dataof(target).points`, `time(90)` sonucu `1m 30s`, `top(data.all, 'data.points', 10)`, `inside(player, around(data.server.spot, 20))`, `luck(settings.prizes, 'luck')`.

## Kendi blokların

```json
"blocks": [{ "name": "reward", "args": ["who", "amount"], "do": [
  { "earn": "amount", "for": "who" },
  { "answer": "who.money" }] }]
```

`{"call": "reward", "with": {"who": "player", "amount": "10"}}` ile kullan. İçinde hatırladığın değerler içinde kalır.

## Kendi sayfan

`page`, kendi görünümü olan eksiksiz bir HTML sayfasıdır. Kapalı bir çerçevede çalışır: Dash'e erişim, çerez ve ağ yoktur. `dashModule` nesnesi `name`, `version`, `state`, `settings` ve `data` içerir (`data.server` içindeki değerler).

## Sınırlar

Bir çalıştırma 10.000 adımdan veya 100 ms'den sonra biter (bekleme sayılmaz). Bir dakikada 20 hatadan sonra Dash modülü kapatır ve nedenini gösterir.
