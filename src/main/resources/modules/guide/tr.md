# Dash modülleri yapmak

Modül, tek bir JSON dosyasıdır. İçinde program kodu yoktur: hazır adımları birleştirirsin, Dash da onları çalıştırır. Aynı dosya Paper, NeoForge ve Fabric üzerinde çalışır.

1. Dash'te **Modüller** sayfasını aç ve örnek dosyayı indir.
2. Dosyayı herhangi bir metin düzenleyiciyle değiştir.
3. **Kendi modüllerin** altında ekle. Dash dosyayı denetler, neyin nerede yanlış olduğunu söyler.
4. **Önce tek başına dene** düğmesine bas ve kendi oyuncu adını yaz. Modülü yalnızca sen fark edersin, ayrı veriler kullanır ve konsol komutları yalnızca günlüğe yazılır. Çalışıyorsa **Herkese aç** düğmesine bas.

Bir modülü değiştirmek için yeni dosyayı tekrar ekle. Ayarlar ve veriler kalır.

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
| `lists` | Modülün sayfasındaki düğmeli listeler. |
| `texts`, `languages` | Oyunculara gösterilen metinler ve çevirileri. |
| `page` | İsteğe bağlı: kendi HTML sayfan. |
| `share` | `true`: yöneticiler `data.player` öğesini tek bir NeoDash'teki tüm sunucularda aynı tutabilir. |

`"//"` anahtarı her yerde bir yorum içerebilir.

## Ayarlar

`{"id": "max", "type": "number", "label": "Homes per player", "help": "...", "default": 3, "min": 1, "max": 100}`

Türler: `text` (renk ve değer içeren tek satır), `lines` (birden çok satır), `number`, `toggle`, `choice` (`options` ile), `word`, `words` (değer içermeyen düz metin), `commands` (konsol komutları, yalnızca `run` adımı için) ve `table` (satırlar, `columns` ile). `"pick": "items"` (veya `item`, `sound`, `worlds`), yöneticilerin yazmak yerine resimlerden veya adlardan seçmesini sağlar.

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

`{"seconds": 10, "for": "players", "do": [...]}` her oyuncu için, `"for": "server"` ile yalnızca bir kez çalışır.

## Adımlar

Her adımda `"when": "formula"` olabilir. Oyuncu adımları, onları başlatan oyuncuya veya `"for": "formula"` ile seçilene uygulanır.

| Adım | Ne yapar |
| --- | --- |
| `{"tell": "text"}` | Oyuncuya mesaj. |
| `{"fail": "text"}` | Mesaj, ardından son. |
| `{"broadcast": "text", "node": "use"}` | Herkese veya yalnızca bir yetkisi olanlara mesaj. |
| `{"if": "formula", "then": [...], "else": [...]}` | Bir karar. |
| `{"each": "name", "in": "list", "do": [...]}` | Her değer için tekrarla. |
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
| `{"sidebar": "title", "lines": "settings.lines"}`, `{"sidebar": false}` | Sağdaki pano. |
| `{"tablist": "text above", "footer": "text below"}`, `{"tabname": "text"}` | Oyuncu listesi. |
| `{"open": "workbench"}` | Ayrıca `enderchest` ve `trash`. |
| `{"menu": "title", "items": [{"item": "'diamond'", "name": "text", "lore": "text", "do": [...]}]}` | Tıklanabilir bir menü. Bir düğmede ayrıca `"each": "row", "in": "settings.goods"` (her giriş için bir düğme), `"slot": "5"`, `"when"` ve `"close": true` olabilir. `click`; left, right veya shift değeridir. |
| `{"earn": "100"}`, `{"charge": "50", "else": [...]}` | Para. Yeterli değilse `else` çalışır ve çalıştırma biter. |
| `{"take": "'diamond 3'", "else": [...]}` | Aynı şekilde eşya alır. |
| `{"perform": "spawn"}` | Oyuncu, kendi yetkileriyle bir komut çalıştırır. |
| `{"kick": "text"}`, `{"skipnight": true}`, `{"log": "text"}` | Oyuncuyu at, geceyi atla, modülün günlüğüne yaz. |

## Metinler ve formüller

Metinler renkler (`&a`, `&#ff8800`), değerler (`{player.name}`) ve bağlantılar içerebilir: `[[Click me|/spawn]]`. Süslü parantez için `{{` yaz. Oyuncuların yazdıkları her zaman düz metin olarak eklenir.

Formüllerde `+ - * / %`, `== != < <= > >=`, `&& || !`, `a ? b : c`, `'text'`, `[lists]`, `a.b` ve `a[b]` kullanılabilir.

| Ad | İçeriği |
| --- | --- |
| `player` | `name id world x y z place health maxhealth food level ping mode op flying canfly sneaking sleeping vanished frozen god idle playtime kills deaths money balance` |
| `settings`, `texts` | Ayarların ve metinlerin. |
| `data.player`, `data.server`, `data.all` | Kayıtlı değerler: oyuncunun, sunucunun ve herkesin (`id`, `name` ve `data` içeren satırlar). |
| `session.player`, `session.server` | Oyuncu çıkana veya modül durana kadar geçerli değerler. |
| `server` | `online max tps world worlds time night bank` |

İşlevler: `count has keys values entries first last join split where sort top nested pick plus lower upper trim contains starts ends replace slice round floor min max abs number text random time now date either id distance place color plain online player can dataof sessionof inventory money price richest command`

Örnekler: `where(online(), 'sleeping')`, `can(player, 'others')`, `dataof(target).points`, `time(90)` sonucu `1m 30s`, `top(data.all, 'data.points', 10)`.

## Kendi sayfan

`page`, kendi görünümü olan eksiksiz bir HTML sayfasıdır. Kapalı bir çerçevede çalışır: Dash'e erişim, çerez ve ağ yoktur. `dashModule` nesnesi `name`, `version`, `state`, `settings` ve `data` içerir (`data.server` içindeki değerler).

## Sınırlar

Bir çalıştırma 10.000 adımdan veya 100 ms'den sonra biter (bekleme sayılmaz). Bir dakikada 20 hatadan sonra Dash modülü kapatır ve nedenini gösterir.
