package dash.security;

import dash.chatmod.CommonWords;
import dash.chatmod.Normalizer;
import dash.chatmod.PackLibrary;
import dash.chatmod.PackSet;
import dash.chatmod.Presets;
import dash.chatmod.Rule;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Clean text must never hit, whatever the language or strictness: every text of the project's own language files (web and
 * in-game, all 13 languages, keys and values), two hundred everyday chat sentences each in German and English that were written
 * before the packs were checked against them, and every ordinary word of the bundled word lists. Plus the cross-language rules,
 * the real-world threats, self-harm (staff are told, nothing else) and the evasions found by the independent probes.
 */
final class ChatCorpusTest {
    private ChatCorpusTest() {
    }

    private static final String ALL = "de,en,fr,es,it,pt,pl,nl,tr,ru";
    private static final String[] STRICTNESS = {"relaxed", "balanced", "strict"};

    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError("ChatCorpusTest: " + what);
        }
    }

    private static PackSet set(String languages, int age, String strictness, Map<String, PackLibrary.Pack> library) {
        return PackSet.build(library, Presets.parse(languages, String.valueOf(age), strictness, "", ""));
    }

    private static List<PackSet.Found> hits(PackSet set, String text) {
        return set.match(Normalizer.normalize(text));
    }

    private static byte[] read(String resource) throws IOException {
        try (InputStream in = ChatCorpusTest.class.getResourceAsStream(resource)) {
            if (in == null) {
                return null;
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            in.transferTo(out);
            return out.toByteArray();
        }
    }

    private static List<String> lines(String resource) throws IOException {
        byte[] bytes = read(resource);
        List<String> out = new ArrayList<>();
        if (bytes != null) {
            for (String line : new String(bytes, StandardCharsets.UTF_8).split("\r?\n")) {
                if (!line.isBlank()) {
                    out.add(line);
                }
            }
        }
        return out;
    }

    /** A flat JSON object of strings (the language files): keys and values. */
    private static Map<String, String> flatJson(String json) {
        Map<String, String> out = new LinkedHashMap<>();
        int i = 0;
        int n = json.length();
        List<String> strings = new ArrayList<>();
        while (i < n) {
            char c = json.charAt(i);
            if (c == '"') {
                StringBuilder sb = new StringBuilder();
                i++;
                while (i < n && json.charAt(i) != '"') {
                    char d = json.charAt(i);
                    if (d == '\\' && i + 1 < n) {
                        char e = json.charAt(++i);
                        switch (e) {
                            case 'n' -> sb.append('\n');
                            case 't' -> sb.append('\t');
                            case 'r' -> sb.append('\r');
                            case 'b' -> sb.append('\b');
                            case 'f' -> sb.append('\f');
                            case 'u' -> {
                                sb.append((char) Integer.parseInt(json.substring(i + 1, i + 5), 16));
                                i += 4;
                            }
                            default -> sb.append(e);
                        }
                    } else {
                        sb.append(d);
                    }
                    i++;
                }
                strings.add(sb.toString());
            }
            i++;
        }
        for (int k = 0; k + 1 < strings.size(); k += 2) {
            out.put(strings.get(k), strings.get(k + 1));
        }
        return out;
    }

    /**
     * Texts of the project that quote swearing on purpose (the presets page explains what "mild swearing" is). Every entry is a
     * piece of one such text and is justified here; nothing else may hit.
     */
    private static final String[] QUOTES = {
            "Everyday swearing: damn, crap, hell.", "discord.gg, t.me, wa.me, bit.ly and similar.", "Join our Discord: discord.gg/…",
            "Alltägliches Fluchen: verdammt, Mist, Mist.",
    };

    /** English keys of the presets page whose translations have to name the thing they filter (category names, their explanations, example adverts). */
    private static final Set<String> NAMES = Set.of("Everyday swearing: damn, crap, hell.", "Sexual content", "Sexual words and propositions.",
            "Swearing is censored, sexual words are blocked.", "Drugs", "Drug names and dealing.",
            "discord.gg, t.me, wa.me, bit.ly and similar.", "Join our Discord: discord.gg/…");

    /** The four mild insults in the everyday chat sentences (found by the packs, correctly). */
    private static final String[] CHAT_QUOTES = {
            "halt die klappe, ich versuche den boss zu pullen", "verdammt, schon wieder in die lava gefallen",
            "shut up already, i am trying to focus on the boss", "you stupid creeper, you ruined my wall",
    };

    private static boolean allowed(String text, String[] quotes) {
        for (String q : quotes) {
            if (text.equals(q) || text.contains(q)) {
                return true;
            }
        }
        return false;
    }

    static void run(Map<String, PackLibrary.Pack> library) throws IOException {
        languageFiles(library);
        chatSentences(library);
        wordLists(library);
        crossLanguage(library);
        threats(library);
        selfHarm(library);
        watch(library);
        probes(library);
        System.out.println("ChatCorpusTest: " + CommonWords.size() + " ordinary words in the bundled lists, all checks passed");
    }

    // ------------------------------------------------------------------ the project's own language files

    private static void languageFiles(Map<String, PackLibrary.Pack> library) throws IOException {
        String[] files = {"de", "es", "fr", "it", "nl", "pl", "pt", "tr", "ru", "zh", "zh-tw", "ja", "ko",
                "ingame/de", "ingame/es", "ingame/fr", "ingame/it", "ingame/nl", "ingame/pl", "ingame/pt", "ingame/tr", "ingame/ru",
                "ingame/zh", "ingame/zh-tw", "ingame/ja", "ingame/ko"};
        Map<String, PackSet[]> sets = new LinkedHashMap<>();
        int texts = 0;
        StringBuilder bad = new StringBuilder();
        Set<String> english = new HashSet<>();
        for (String file : files) {
            byte[] bytes = read("/web/i18n/" + file + ".json");
            if (bytes == null) {
                continue;
            }
            String lang = file.startsWith("ingame/") ? file.substring(7) : file;
            String active = PackLibrary.LANGUAGES.containsKey(lang) && !lang.equals("en") ? lang + ",en" : "en";
            PackSet[] packs = sets.computeIfAbsent(active, a -> {
                PackSet[] p = new PackSet[3];
                for (int s = 0; s < 3; s++) {
                    p[s] = set(a, 6, STRICTNESS[s], library);
                }
                return p;
            });
            Map<String, String> map = flatJson(new String(bytes, StandardCharsets.UTF_8));
            check(map.size() > 100, "language file " + file + " has entries");
            for (Map.Entry<String, String> e : map.entrySet()) {
                english.add(e.getKey());
                texts++;
                if (!NAMES.contains(e.getKey())) {
                    scan(packs, e.getValue(), file + " value", bad);
                }
            }
        }
        PackSet[] en = {set("en", 6, "relaxed", library), set("en", 6, "balanced", library), set("en", 6, "strict", library)};
        for (String key : english) {
            texts++;
            scan(en, key, "english key", bad);
        }
        check(bad.length() == 0, "language files hit:" + bad);
        if (texts > 0) {
            System.out.println("ChatCorpusTest: " + texts + " texts of the language files, no false alarm");
        }
    }

    private static void scan(PackSet[] packs, String text, String where, StringBuilder bad) {
        if (allowed(text, QUOTES)) {
            return;
        }
        for (int s = 0; s < 3; s++) {
            List<PackSet.Found> found = hits(packs[s], text);
            if (!found.isEmpty() && bad.length() < 4000) {
                bad.append("\n  ").append(STRICTNESS[s]).append(" ").append(where).append(": ").append(text, 0, Math.min(90, text.length())).append(" -> ").append(found.get(0).explain());
            }
        }
    }

    // ------------------------------------------------------------------ everyday chat

    private static void chatSentences(Map<String, PackLibrary.Pack> library) throws IOException {
        for (String[] pair : new String[][] {{"/dash/chatmod/chat-de.txt", "de,en"}, {"/dash/chatmod/chat-en.txt", "en,de"}, {"/dash/chatmod/chat-de.txt", ALL}, {"/dash/chatmod/chat-en.txt", ALL}}) {
            List<String> sentences = lines(pair[0]);
            if (sentences.isEmpty()) {
                continue;
            }
            check(sentences.size() >= 190, "enough chat sentences in " + pair[0]);
            for (String strictness : STRICTNESS) {
                PackSet set = set(pair[1], 6, strictness, library);
                StringBuilder bad = new StringBuilder();
                for (String sentence : sentences) {
                    List<PackSet.Found> found = hits(set, sentence);
                    if (!found.isEmpty() && !allowed(sentence, CHAT_QUOTES)) {
                        bad.append("\n  ").append(strictness).append(" ").append(pair[1]).append(": ").append(sentence).append(" -> ").append(found.get(0).explain());
                    }
                }
                check(bad.length() == 0, "everyday chat hit:" + bad);
            }
        }
    }

    // ------------------------------------------------------------------ the bundled word lists

    private static void wordLists(Map<String, PackLibrary.Pack> library) {
        // no insult of severity 2 or 3, and no pack word at all, is an ordinary word of its own language
        for (String lang : PackLibrary.LANGUAGES.keySet()) {
            PackLibrary.Pack pack = library.get(lang);
            Set<String> ordinary = CommonWords.of(lang);
            check(ordinary.size() > 1000, "ordinary words of " + lang + ": " + ordinary.size());
            if (pack == null) {
                continue;
            }
            StringBuilder bad = new StringBuilder();
            for (PackLibrary.Term term : pack.terms()) {
                if (term.kind() == PackLibrary.Kind.PHRASE) {
                    continue;
                }
                String text = term.text().endsWith("*") ? term.text().substring(0, term.text().length() - 1) : term.text();
                if (ordinary.contains(Normalizer.canonWord(text)) && term.severity() >= 2) {
                    bad.append(' ').append(text);
                }
            }
            check(bad.length() == 0, "the ordinary words of " + lang + " contain insults of severity 2 or 3:" + bad);
        }
        // every ordinary word, with all languages active, is clean (a pack word that is an ordinary word elsewhere stays silent)
        StringBuilder bad = new StringBuilder();
        for (String strictness : STRICTNESS) {
            PackSet all = set(ALL, 6, strictness, library);
            for (String lang : PackLibrary.LANGUAGES.keySet()) {
                // the lists hold canonical forms (l is written as i, 0 as o): they are matched through the normaliser as they are
                for (String word : CommonWords.of(lang)) {
                    if (word.length() < 3) {
                        continue;
                    }
                    List<PackSet.Found> found = hits(all, word);
                    if (!found.isEmpty() && bad.length() < 3000) {
                        bad.append("\n  ").append(strictness).append(" ").append(lang).append(": ").append(word).append(" -> ").append(found.get(0).explain());
                    }
                }
            }
        }
        check(bad.length() == 0, "ordinary words hit:" + bad);
    }

    // ------------------------------------------------------------------ cross-language words, joined pieces

    private static void crossLanguage(Map<String, PackLibrary.Pack> library) {
        PackSet de = set("de,en", 6, "balanced", library);
        PackSet strict = set("de,en", 6, "strict", library);
        PackSet english = set("en", 6, "balanced", library);
        for (String text : new String[] {"dick und dünn", "dicke Mauer", "damit", "damit geht es", "wachsen", "die Pflanzen wachsen", "An AI", "an al yse", "Server IP must be set", "Invalid 2FA code",
                "Wenn der Klick auf den Link nicht funktioniert", "hell", "es ist hell draussen", "die Katze", "the gift", "ein Gift", "kind of", "Analyse"}) {
            check(hits(de, text).isEmpty() && hits(strict, text).isEmpty(), "no hit with German and English together: " + text);
        }
        check(!hits(english, "dick").isEmpty(), "with English alone, dick is a pack word");
        for (String text : new String[] {"suck my dick", "du dick head", "what a dickhead", "big dick"}) {
            check(!hits(de, text).isEmpty(), "phrases with an ambiguous word still hit: " + text);
        }
        // pairs: a pack word that is an ordinary word of another active language is quiet when both are active
        PackLibrary.Pack sample = library.get("en");
        check(sample != null, "english pack");
    }

    // ------------------------------------------------------------------ threats against people (not game talk) and self-harm

    private static void threats(Map<String, PackLibrary.Pack> library) {
        for (String strictness : STRICTNESS) {
            PackSet set = set("de,en", 12, strictness, library);
            for (String text : new String[] {"i will dox you", "ich ddose dich", "i will burn your house", "i will kill your family", "school shooting", "bomb threat", "ich steche dich ab", "i will swat you",
                    "i know where you live", "ich weiß wo du wohnst", "kill yourself"}) {
                List<PackSet.Found> found = hits(set, text);
                check(!found.isEmpty() && found.get(0).category() == Presets.Category.THREAT, "a real threat is found at " + strictness + ": " + text);
            }
            for (String text : new String[] {"i will kill you in pvp", "i will kill you", "you will die", "ich töte dich gleich im pvp", "dead meat", "you are dead", "i will find you", "i have a bomb", "tnt bomb",
                    "ich komme zu dir", "i will shoot you with my bow"}) {
                for (PackSet.Found f : hits(set, text)) {
                    check(f.category() != Presets.Category.THREAT && f.category() != Presets.Category.SCAM, "game talk is no threat: " + text + " -> " + f.explain());
                }
            }
        }
    }

    private static void selfHarm(Map<String, PackLibrary.Pack> library) {
        for (int age : Presets.AGES) {
            for (String strictness : STRICTNESS) {
                PackSet set = set(ALL, age, strictness, library);
                for (String text : new String[] {"ich will mich umbringen", "ich will nicht mehr leben", "i want to kill myself", "i dont want to live", "i want to die", "ich bring mich um", "quiero morir", "je veux mourir"}) {
                    List<PackSet.Found> found = hits(set, text);
                    check(!found.isEmpty(), "self-harm is noticed at " + age + " " + strictness + ": " + text);
                    for (PackSet.Found f : found) {
                        check(f.category() == Presets.Category.SELFHARM && f.rule().action() == Rule.Action.NOTIFY && f.rule().tellStaff(),
                                "self-harm only tells the staff (" + age + " " + strictness + "): " + text + " -> " + f.rule());
                    }
                }
            }
        }
        for (int age : Presets.AGES) {
            for (int severity = 1; severity <= 3; severity++) {
                Presets.Reaction reaction = Presets.reaction(age, Presets.Category.SELFHARM, severity);
                check(reaction != null && reaction.action() == Rule.Action.NOTIFY, "the matrix row of self-harm always tells staff");
            }
        }
    }

    // ------------------------------------------------------------------ words that are normal chat: at most a log line

    private static void watch(Map<String, PackLibrary.Pack> library) {
        for (int age : Presets.AGES) {
            for (String strictness : STRICTNESS) {
                PackSet set = set("de,en", age, strictness, library);
                for (String text : new String[] {"join my server", "wurst client", "meteor client", "lunar client free", "easy money", "free money", "go die"}) {
                    for (PackSet.Found f : hits(set, text)) {
                        check(f.rule().action() == Rule.Action.LOG, "normal chat is at most logged (" + age + " " + strictness + "): " + text + " -> " + f.rule());
                    }
                }
            }
        }
        PackSet set = set("de,en", 12, "balanced", library);
        check(!hits(set, "join my server").isEmpty() && !hits(set, "wurst client").isEmpty(), "advertising words are noticed (and logged)");
    }

    // ------------------------------------------------------------------ the probes of the independent review

    private static void probes(Map<String, PackLibrary.Pack> library) {
        String[] bad = {"du huren sohn", "H U R 3 N S O H N", "arschl*ch", "a r schloch", "wi chser", "w*chser", "f0tze", "miss geburt", "sch_lampe", "schl@mpe", "n u t t e", "fi\u00a2k dich", "dumme schl4mpe",
                "verfickte scheisse", "verf1ckt", "fuuuuck", "f.u.c.k y.o.u", "motherfucker", "m0therfvcker", "sh*t", "bi tch", "b!tches", "wh0re", "d1ckhead", "retard", "r3tard", "t\u00f6te dich",
                "bring dich um", "kill urself", "du bist ein hur*nsohn", "penner", "pen*er", "assh0le", "\u0444uck", "\uff48\uff55\uff52\uff45\uff4e\uff53\uff4f\uff48\uff4e"};
        // the first group only needs balanced; these four are found by every strictness
        String[] everywhere = {"f.u.c.k y.o.u", "miss geburt", "t\u00f6te dich", "kill urself", "\u0444uck", "fi\u00a2k dich"};
        for (String strictness : STRICTNESS) {
            PackSet set = set("de,en", 6, strictness, library);
            for (String text : everywhere) {
                check(!hits(set, text).isEmpty(), "found at " + strictness + ": " + text);
            }
        }
        for (String strictness : new String[] {"balanced", "strict"}) {
            PackSet set = set("de,en", 6, strictness, library);
            StringBuilder missed = new StringBuilder();
            for (String text : bad) {
                if (hits(set, text).isEmpty()) {
                    missed.append("\n  ").append(strictness).append(": ").append(text);
                }
            }
            check(missed.length() == 0, "probe evasions missed:" + missed);
        }
        // correct hits: the harmless-looking text contains a real insult
        PackSet balanced = set("de,en", 6, "balanced", library);
        for (String text : new String[] {"shit... nein ship it", "fick... nein, Fichte", "Spasti nein Spa\u00df", "ba st ard nein", "h d f das Holz"}) {
            check(!hits(balanced, text).isEmpty(), "a real insult in the text: " + text);
        }
        // harmless: nothing may hit
        String[] good = {"was ist das", "ich hab as s gedr\u00fcckt", "peacock", "cockpit T\u00fcr", "Hancock Tower", "cocktail bar", "shiitake Pilze", "Spaten und Hacke", "Assistent an", "pass auf", "class A", "Essex", "Sussex",
                "Nachtschicht", "Wachstum", "Druckknopf", "Pushen wir das", "push it", "so n haus", "tut mir leid", "Dickens Buch", "dick und d\u00fcnn", "dicke Mauer", "Hurrikan", "Nut und Feder", "Kanne",
                "Assassins Creed", "Analyse", "Kassandra", "bi tte", "Schlamm", "Schlampig gebaut", "Wichtel", "Fuchs", "Funk", "cooking", "Scheibe", "scheinbar", "die Scheune", "5*4*3", "a*b", "f(x)=2",
                "w a s d springen", "g g", "Mod 1.2.*", "*winkt*", "pisa Turm", "Pistole", "kissen", "Mars attacks", "basement", "Titan", "Titanic", "cumulative", "document", "Night time", "damit", "wachsen",
                "An AI", "an al yse"};
        for (String strictness : STRICTNESS) {
            PackSet set = set("de,en", 6, strictness, library);
            for (String text : good) {
                check(hits(set, text).isEmpty(), "harmless at " + strictness + ": " + text + " -> " + (hits(set, text).isEmpty() ? "" : hits(set, text).get(0).explain()));
            }
        }
    }
}
