package dash.modules;

import java.util.HashMap;
import java.util.Map;

/** The few sentences the engine itself says to players, in the language of their game. */
public final class ModuleWords {
    private static final String[] KEYS = {"denied", "offline", "usage", "number", "cooldown", "players", "nospot"};
    private static final Map<String, Map<String, String>> ALL = new HashMap<>();

    static {
        add("en", "You may not use this command.", "% is not online.", "Usage: %", "% is not a number.", "Please wait %.", "Only players can use this command.", "No safe place was found. Please try again.");
        add("de", "Du darfst diesen Befehl nicht benutzen.", "% ist nicht online.", "Benutzung: %", "% ist keine Zahl.", "Bitte warte noch %.", "Diesen Befehl können nur Spieler benutzen.", "Es wurde kein sicherer Ort gefunden. Bitte versuche es noch einmal.");
        add("es", "No puedes usar este comando.", "% no está en línea.", "Uso: %", "% no es un número.", "Espera %.", "Solo los jugadores pueden usar este comando.", "No se encontró un lugar seguro. Inténtalo de nuevo.");
        add("fr", "Vous ne pouvez pas utiliser cette commande.", "% n'est pas en ligne.", "Utilisation : %", "% n'est pas un nombre.", "Veuillez attendre %.", "Seuls les joueurs peuvent utiliser cette commande.", "Aucun endroit sûr trouvé. Veuillez réessayer.");
        add("it", "Non puoi usare questo comando.", "% non è online.", "Uso: %", "% non è un numero.", "Attendi %.", "Solo i giocatori possono usare questo comando.", "Nessun posto sicuro trovato. Riprova.");
        add("ja", "このコマンドは使用できません。", "%はオンラインではありません。", "使い方: %", "%は数値ではありません。", "あと%お待ちください。", "このコマンドはプレイヤーのみ使用できます。", "安全な場所が見つかりませんでした。もう一度お試しください。");
        add("ko", "이 명령어를 사용할 수 없습니다.", "%님은 접속 중이 아닙니다.", "사용법: %", "%은(는) 숫자가 아닙니다.", "% 기다려 주세요.", "플레이어만 사용할 수 있는 명령어입니다.", "안전한 장소를 찾지 못했습니다. 다시 시도해 주세요.");
        add("nl", "Je mag dit commando niet gebruiken.", "% is niet online.", "Gebruik: %", "% is geen getal.", "Wacht nog %.", "Alleen spelers kunnen dit commando gebruiken.", "Geen veilige plek gevonden. Probeer het opnieuw.");
        add("pl", "Nie możesz użyć tej komendy.", "% nie jest online.", "Użycie: %", "% nie jest liczbą.", "Poczekaj %.", "Tylko gracze mogą użyć tej komendy.", "Nie znaleziono bezpiecznego miejsca. Spróbuj ponownie.");
        add("pt", "Você não pode usar este comando.", "% não está online.", "Uso: %", "% não é um número.", "Aguarde %.", "Somente jogadores podem usar este comando.", "Nenhum lugar seguro encontrado. Tente novamente.");
        add("ru", "Вы не можете использовать эту команду.", "Игрок % не в сети.", "Использование: %", "% — не число.", "Подождите %.", "Эту команду могут использовать только игроки.", "Безопасное место не найдено. Попробуйте ещё раз.");
        add("tr", "Bu komutu kullanamazsın.", "% çevrimiçi değil.", "Kullanım: %", "% bir sayı değil.", "Lütfen % bekle.", "Bu komutu yalnızca oyuncular kullanabilir.", "Güvenli bir yer bulunamadı. Lütfen tekrar dene.");
        add("zh", "你不能使用此命令。", "%不在线。", "用法：%", "%不是数字。", "请等待%。", "只有玩家可以使用此命令。", "没有找到安全的地点，请重试。");
        add("zh_tw", "你不能使用此指令。", "%不在線上。", "用法：%", "%不是數字。", "請等待%。", "只有玩家可以使用此指令。", "找不到安全的地點，請再試一次。");
    }

    private ModuleWords() {
    }

    private static void add(String language, String... texts) {
        Map<String, String> map = new HashMap<>();
        for (int i = 0; i < KEYS.length; i++) {
            map.put(KEYS[i], "§c" + texts[i]);
        }
        ALL.put(language, map);
    }

    public static String get(String language, String key) {
        String l = language == null ? "" : language.toLowerCase(java.util.Locale.ROOT);
        Map<String, String> map = ALL.get(l);
        if (map == null) {
            map = ALL.getOrDefault(l.length() >= 2 ? l.substring(0, 2) : "en", ALL.get("en"));
        }
        return map.get(key);
    }
}
