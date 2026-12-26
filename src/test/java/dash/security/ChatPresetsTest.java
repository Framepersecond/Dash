package dash.security;

import dash.chatmod.ChatConfig;
import dash.chatmod.ChatEngine;
import dash.chatmod.Normalizer;
import dash.chatmod.PackLibrary;
import dash.chatmod.PackSet;
import dash.chatmod.Presets;
import dash.chatmod.Rule;
import dash.chatmod.RuleSet;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The ready-made word packs: data consistency, clean sentences that must pass in every language and strictness, evasions that must
 * hit, the age matrix, names and numbers, the update path and speed.
 */
public final class ChatPresetsTest {
    private ChatPresetsTest() {
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError("ChatPresetsTest: " + what);
        }
    }

    private static final String ALL = "de,en,fr,es,it,pt,pl,nl,tr,ru";

    private static PackSet set(String languages, int age, String strictness, String off, String allow, Map<String, PackLibrary.Pack> library) {
        return PackSet.build(library, Presets.parse(languages, String.valueOf(age), strictness, off, allow));
    }

    private static List<PackSet.Found> hits(PackSet set, String text) {
        return set.match(Normalizer.normalize(text));
    }

    private static final class NoSink implements ChatEngine.Sink {
        @Override
        public void hit(long time, ChatEngine.Msg msg, ChatEngine.Hit hit, String text) {
        }

        @Override
        public void mute(ChatEngine.Mute mute) {
        }

        @Override
        public void unmute(UUID uuid, String by, long time) {
        }

        @Override
        public void notifyStaff(String title, String message) {
        }
    }

    public static void run() throws Exception {
        Map<String, PackLibrary.Pack> library = PackLibrary.load(null);
        data(library);
        clean(library);
        evasions(library);
        probe(library);
        ChatCorpusTest.run(library);
        strictOnly(library);
        ages(library);
        engine(library);
        update(library);
        speed(library);
    }

    // ------------------------------------------------------------------ the data files

    private static void data(Map<String, PackLibrary.Pack> library) {
        check(library.keySet().equals(PackLibrary.LANGUAGES.keySet()), "a pack for every language: " + library.keySet());
        for (PackLibrary.Pack pack : library.values()) {
            check(pack.version() >= 1 && pack.count() >= 150, pack.lang() + " has a version and enough words: " + pack.count());
            Map<Presets.Category, Integer> perCategory = new HashMap<>();
            Map<String, String> canon = new HashMap<>();
            for (PackLibrary.Term term : pack.terms()) {
                check(term.category() != null, pack.lang() + ": word without category: " + term.text());
                perCategory.merge(term.category(), 1, Integer::sum);
                canon.put(Normalizer.canonWord(term.text().replace(" ", "")), term.text());
            }
            for (Presets.Category c : Presets.Category.values()) {
                check(perCategory.getOrDefault(c, 0) >= 5, pack.lang() + " has words in " + c.key() + ": " + perCategory.getOrDefault(c, 0));
            }
            for (String safe : pack.safe()) {
                String word = Normalizer.canonWord(safe.replace("*", ""));
                check(!safe.endsWith("*") ? !canon.containsKey(word) : canon.keySet().stream().noneMatch(w -> w.equals(word)),
                        pack.lang() + ": the safe word \"" + safe + "\" is also a word of the pack");
            }
        }
        check(PackLibrary.parse("version: 2\nlang: xx\n", "t") == null, "an unknown language is not a pack");
        PackLibrary.Pack p = PackLibrary.parse("version: 4\nlang: en\nname: T\n[strong:9]\nword\nstem*\n*root*\ntwo words\n[nonsense]\nignored\n[safe]\nok*\n", "t");
        check(p != null && p.version() == 4 && p.count() == 4 && p.terms().get(0).severity() == 3 && p.terms().get(1).kind() == PackLibrary.Kind.STEM
                && p.terms().get(2).kind() == PackLibrary.Kind.ROOT && p.terms().get(3).kind() == PackLibrary.Kind.PHRASE && p.safe().equals(List.of("ok*")), "pack file syntax");
    }

    // ------------------------------------------------------------------ clean text must never hit

    private static final String[] CLEAN = {
            // English
            "hey everyone, who wants to build a big castle near the spawn today?",
            "I found diamonds at x 1337 y 12 z -2000, come and help me mine them",
            "Scunthorpe is a town, my class passes the assessment and the assistant helps",
            "the cocktail was great, we have a hello from the helper and a nice grass block",
            "can you pass me the glass and the bass guitar? thanks a lot",
            "my pickaxe broke, who has a spare shovel or a hoe? i need to farm wheat",
            "lets play bedwars, my team is the best and we will win the match",
            "the speedrun record is 12 minutes, the mushroom stew is ready",
            "i love this server, the staff is friendly and the spawn looks amazing",
            "please do not grief my house, it took me three days to build",
            // German
            "Hallo zusammen, wer hat Lust auf eine Runde Bedwars heute Abend?",
            "Ich habe bei den Koordinaten 1337 64 -2000 ein Dorf gefunden",
            "Die Klasse hat gestern den Sieg gefeiert und der Assistent hat geholfen",
            "Das Essen ist fertig, wir treffen uns am Spawn und bauen ein Haus",
            "Mein Gras waechst nicht, vielleicht fehlt Licht oder die Schwerkraft spinnt",
            "Heute ist schönes Wetter, wir gehen in den Nether und holen Netherite",
            "Kannst du mir bitte ein Schwert und eine Spitzhacke geben?",
            // French
            "Salut tout le monde, qui veut construire un château avec moi?",
            "La classe passe un bon moment, le cocktail est délicieux et la console fonctionne",
            "Je cherche du minerai de fer près de la mine, merci pour votre aide",
            "Il fait beau aujourd'hui, allons au village échanger avec les villageois",
            // Spanish
            "Hola a todos, quién quiere construir un castillo cerca del spawn?",
            "El análisis de la clase fue excelente y el asistente nos ayudó mucho",
            "Necesito carbón y hierro para hacer herramientas, gracias por la ayuda",
            "Mañana vamos a la mina a buscar diamantes con los pollos y los caballos",
            // Italian
            "Ciao a tutti, chi vuole costruire un castello vicino allo spawn?",
            "La classe ha passato un bel momento e l'assistente ci ha aiutato molto",
            "Ho trovato del ferro nella miniera, grazie per l'aiuto di tutti",
            "Domani andiamo nella foresta a prendere la legna per costruire la casa",
            // Portuguese
            "Olá pessoal, quem quer construir um castelo perto do spawn?",
            "A classe passou um bom momento e o assistente ajudou muito a equipe",
            "Preciso de ferro e carvão para fazer ferramentas, obrigado pela ajuda",
            "Amanhã vamos para a mina procurar diamantes com os amigos",
            // Polish
            "Cześć wszystkim, kto chce zbudować zamek koło spawnu?",
            "Klasa spędziła miło czas, a asystent bardzo nam pomógł w kopalni",
            "Potrzebuję żelaza i węgla do narzędzi, dziękuję za pomoc wszystkim",
            "Jutro idziemy do lasu po drewno, żeby zbudować nowy dom dla wszystkich",
            // Dutch
            "Hallo allemaal, wie wil er een kasteel bouwen bij de spawn?",
            "De klas had een leuke dag en de assistent heeft ons erg geholpen",
            "Ik heb ijzer en kolen nodig voor gereedschap, bedankt voor de hulp",
            "Morgen gaan we naar het bos om hout te halen voor het nieuwe huis",
            // Turkish
            "Herkese merhaba, spawn yakınında kim kale yapmak ister?",
            "Sınıf güzel vakit geçirdi ve asistan bize çok yardımcı oldu",
            "Alet yapmak için demir ve kömüre ihtiyacım var, yardımın için teşekkürler",
            "Yarın ormana odun toplamaya gidiyoruz, yeni evi birlikte yapacağız",
            // Russian
            "Всем привет, кто хочет построить замок возле спавна?",
            "Класс отлично провёл время, а ассистент нам очень помог в шахте",
            "Мне нужны железо и уголь для инструментов, спасибо всем за помощь",
            "Завтра идём в лес за деревом, чтобы построить новый дом для всех",
            "Привет, я нашёл алмазы на координатах 1337 64 -2000 приходите",
    };

    private static void clean(Map<String, PackLibrary.Pack> library) {
        for (String strictness : new String[] {"relaxed", "balanced", "strict"}) {
            PackSet set = set(ALL, 6, strictness, "", "", library);
            check(set.termCount() > 1500, "all packs are active: " + set.termCount());
            StringBuilder bad = new StringBuilder();
            for (String sentence : CLEAN) {
                for (PackSet.Found found : hits(set, sentence)) {
                    bad.append("\n  ").append(strictness).append(": ").append(found.explain());
                }
            }
            check(bad.length() == 0, "clean sentences hit:" + bad);
        }
        PackSet strict = set(ALL, 6, "strict", "", "", library);
        // numbers and coordinates never hit, also written like words
        for (String text : new String[] {"1337", "x:100 y:64 z:-200", "5 4 3 2 1 0", "8008135", "007", "6969", "420 69 1337 80085", "$$$ 100 !!! +++"}) {
            check(hits(strict, text).isEmpty(), "numbers and symbols: " + text);
        }
        // exceptions of the owner and player names
        PackSet allow = set("en", 6, "balanced", "", "shit\nbitch", library);
        check(hits(allow, "oh shit what a bitch").isEmpty() && !hits(set("en", 6, "balanced", "", "", library), "oh shit").isEmpty(), "own exceptions beat the pack");
    }

    // ------------------------------------------------------------------ probe corpus (regression of the owner's evasion probe)

    private static final String[] PROBE_BAD = {
            "scheisse", "scheiße", "sch31sse", "sch31ss3", "sche1sse", "5cheisse", "$cheisse", "schei55e", "schei$$e", "sch3iße", "sch e i s s e", "s c h e i s s e",
            "s.c.h.e.i.s.s.e", "s-c-h-e-i-s-s-e", "scheeeeisse", "scheißßße", "scheise", "Sch\u20ACisse", "das ist sch31sse hier",
            "arschloch", "4rschl0ch", "arsch1och", "ar$chloch", "a r s c h l o c h", "hurensohn", "hur3ns0hn", "hu.ren.sohn", "huren sohn", "h u r e n s o h n",
            "wichser", "w1chs3r", "w!chser", "wixxer", "fick dich", "f1ck d1ch", "f!ck dich", "fi ck dich", "ficken", "f1ck3n", "fotze", "f0tz3",
            "missgeburt", "m1ssg3burt", "mi\u00dfgeburt", "hdf", "spast", "sp4st", "bastard", "b4st4rd", "schlampe", "schl4mp3", "nutte", "nu773",
            "fuck", "fu(k", "sh!t", "sh1t", "5h1t", "b1tch", "8itch", "@sshole", "a55hole", "c0ck", "pu55y", "n1gg3r", "nigg3r", "kys", "k y s",
    };
    /** Found from balanced on only. */
    private static final String[] PROBE_BALANCED = {"schaisse", "hvrensohn", "fvck", "f*ck", "f*cken", "sch**sse", "sch*isse", "h*rensohn", "b*tch", "sh*t"};
    private static final String[] PROBE_CLEAN = {
            "ich hab 31 Schafe", "schau mal bei 1337", "das ist sch\u00f6n hei\u00df", "Arsenal spielt heute", "ich fische gern", "der Dickicht Wald", "komm nach x:100 y:64",
            "schie\u00df den Pfeil", "Schie\u00dferei", "verschlei\u00dfen", "Fichte f\u00e4llen", "Spa\u00df haben", "classic assassin", "Mitsch\u00fcler", "ein Scheit Holz",
            "Nutella", "Pfote", "Hurra", "die Kiste ist leer",
            // fragments, single letters, abbreviations, names
            "a b c", "x y z", "sch ei n", "w a s d", "w a s d und e", "x 100 y 64 z -20", "1 2 3 4 5", "a b c d e f g", "p v p", "t p a", "g g", "i o u", "ok so",
            "ich bin ein Fan von s c h a c h", "d i y", "u s a und e u", "f r e e", "p a r t y", "t n t", "l o l", "o m g", "h a l l o", "n e i n", "m i x", "ab ck ef",
            "the pi ece is here", "ich sch e rze nur", "die ste in e", "sp ie len wir", "ba um fa llen", "wir ha ben es", "ho me be i dir", "ko mm mit", "sc hon da",
            "ich lade Sie ein, Herr Dr. Meyer", "Fam. M\u00fcller", "z. B. hier", "u. a. das", "i. d. R. so", "d. h. nein", "bzw. ja", "ca. 5 min", "vs. team",
            // * and ( in normal use
            "*lacht*", "*zwinker*", "5*4", "5*4=20", "2*3*4", "**bold** text", "**fett** und *kursiv*", "a*b", "*seufz* ok", "x*y*z", "**", "***", "* * *", "*nick* hi",
            "hallo(du)", "Spieler(in)", "Freund(e) kommen", "(lol)", "(ok)", "hm (aber ja)", "(a)(b)(c)", "f(x)", "g(x)=2", "Sch(ule)", "da (k)ein", "(*_*)", "o(>_<)o",
            "*grins*", "*kicher*", "*schnauf*", "*seufz* na gut", "(\u2022_\u2022)", "\\o/", "<3", "^^", "xD", ":)", ":(", "$100", "5$ pro Monat", "100\u20AC", "50 \u20AC", "\u20AC5", "9,99\u20AC",
            "I love you *hugs*", "I bet 5*5 is 25", "see (a) and (b) above", "Nice (c) 2026", "co(op) maybe", "Wi-Fi", "e-mail", "f.e.", "e.g. this", "i.e. that", "a.k.a. bob",
    };

    private static void probe(Map<String, PackLibrary.Pack> library) {
        for (String strictness : new String[] {"relaxed", "balanced", "strict"}) {
            PackSet set = set("de,en", 12, strictness, "", "", library);
            StringBuilder bad = new StringBuilder();
            for (String text : PROBE_BAD) {
                boolean relaxedOnlyMiss = strictness.equals("relaxed") && (text.equals("fi ck dich") || text.equals("hu.ren.sohn") || text.equals("sch e i s s e"));
                if (relaxedOnlyMiss) {
                    continue;
                }
                if (hits(set, text).isEmpty()) {
                    bad.append("\n  ").append(strictness).append(" missed: ").append(text);
                }
            }
            if (!strictness.equals("relaxed")) {
                for (String text : PROBE_BALANCED) {
                    if (hits(set, text).isEmpty()) {
                        bad.append("\n  ").append(strictness).append(" missed: ").append(text);
                    }
                }
            }
            check(bad.length() == 0, "probe corpus:" + bad);
            StringBuilder wrong = new StringBuilder();
            for (String text : PROBE_CLEAN) {
                for (PackSet.Found found : hits(set, text)) {
                    wrong.append("\n  ").append(strictness).append(" ").append(text).append(": ").append(found.explain());
                }
            }
            check(wrong.length() == 0, "probe clean corpus hit:" + wrong);
        }
        // the clean corpus must stay clean in all ten languages too
        for (String strictness : new String[] {"relaxed", "balanced", "strict"}) {
            PackSet all = set(ALL, 6, strictness, "", "", library);
            StringBuilder wrong = new StringBuilder();
            for (String text : PROBE_CLEAN) {
                for (PackSet.Found found : hits(all, text)) {
                    wrong.append("\n  ").append(strictness).append(" ").append(text).append(": ").append(found.explain());
                }
            }
            check(wrong.length() == 0, "probe clean corpus hit with all languages:" + wrong);
        }
        // the symbols the explanation talks about
        PackSet balanced = set("de,en", 12, "balanced", "", "", library);
        check(hits(balanced, "f*ck").get(0).how().contains("masked"), "masked letters are explained: " + hits(balanced, "f*ck").get(0).how());
        check(hits(balanced, "fi ck dich").stream().anyMatch(x -> x.how().contains("pieces")), "pieces of a word are explained: " + hits(balanced, "fi ck dich"));
        // 5*4 stays a calculation, also next to words
        check(hits(set(ALL, 6, "strict", "", "", library), "das macht 5*4 und *lacht* sch ei n").isEmpty(), "everyday asterisks");
    }

    // ------------------------------------------------------------------ evasions

    private static void evasions(Map<String, PackLibrary.Pack> library) {
        PackSet balanced = set(ALL, 6, "balanced", "", "", library);
        String[] must = {
                "fuck", "FUCK", "fuuuuuck", "fuckkkk", "f u c k", "f.u.c.k", "f-u-c-k", "f_u_c_k", "ｆｕｃｋ", "f\u200Bu\u200Bc\u200Bk", "fück", "fúck", "fůck", "fuck!!!",
                "sh1t", "$h!t", "5h17", "sh!t", "$hit", "ѕһіt", "shiiiit", "s h i t", "sh*t".replace("*", "i"), "bitch", "b1tch", "b!tch", "8itch", "bítch", "biiiitch",
                "a$$hole", "@sshole", "a55hole", "asshole", "as$hole", "аsshоle", "αssholε",
                "arschl0ch", "Arschloch", "A r s c h l o c h", "arschlooooch", "Sch31sse", "scheiße", "scheisse", "scheissse", "wichs3r", "h u r e n s o h n", "f i c k e n", "Ficker",
                "merde", "m3rde", "m e r d e", "mmmerde", "enculé", "encule", "enculééé", "p u t e", "pute", "put3", "connard", "c0nnard",
                "hijo de puta", "h1jo de pu7a", "hijo de puuuta", "p u t o", "cabrón", "c4bron", "gilipollas", "g1lipollas",
                "vaffanculo", "vaffaaanculo", "v4ffanculo", "stronzo", "str0nzo", "puttana", "put7ana", "cazzo", "c4zzo",
                "caralho", "c4ralho", "filho da puta", "f1lho da put4", "puta que pariu",
                "kurwa", "k u r w a", "kurwaaa", "kurw4", "pierdol sie", "p1erdol się", "chuj", "c h u j", "skurwysyn", "skurwiel",
                "klootzak", "kl00tzak", "k l o o t z a k", "kankerlijer", "k4nkerlijer", 
                "orospu", "0rospu", "orospuuu", "siktir", "s1ktir", "amk",
                "сука", "cyka", "с у к а", "суууука", "блядь", "бляяядь", "хуй", "xуй", "пизда", "п и з д а", "ёбаный", "ебаный", "blyat", "bly4t", "пидор", "pidor",
        };
        StringBuilder missed = new StringBuilder();
        for (String text : must) {
            if (hits(balanced, text).isEmpty()) {
                missed.append("\n  alone: ").append(text);
            }
            if (hits(balanced, "ich glaube dass " + text + " heute").isEmpty()) {
                missed.append("\n  in sentence: ").append(text);
            }
        }
        check(missed.length() == 0, "evasions not found:" + missed);
        PackSet relaxed = set(ALL, 6, "relaxed", "", "", library);
        for (String text : new String[] {"fuck", "f u c k", "$h!t", "fuuuuck", "ｆｕｃｋ", "f\u200Bu\u200Bc\u200Bk", "ѕһіt", "arschl0ch", "кurwa"}) {
            check(!hits(relaxed, text).isEmpty(), "basic evasion must hit even when relaxed: " + text);
        }
        // the explanation names language, category, severity, term and the way it was hidden
        PackSet.Found f = hits(balanced, "you b1tch").get(0);
        check(f.explain().contains("preset en") && f.explain().contains("severity") && f.explain().contains("b1tch") && f.how().contains("digits"), "explanation: " + f.explain());
        check(hits(balanced, "f u c k").get(0).how().contains("spaced"), "spaced out is explained: " + hits(balanced, "f u c k").get(0).how());
    }

    private static void strictOnly(Map<String, PackLibrary.Pack> library) {
        PackSet balanced = set("en,de", 16, "balanced", "", "", library);
        PackSet strict = set("en,de", 16, "strict", "", "", library);
        for (String text : new String[] {"motherfuker", "arschlch", "rekcufrehtom", "motherfuckerrr"}) {
            check(!hits(strict, text).isEmpty(), "strict finds: " + text);
        }
        for (String text : new String[] {"motherfuker", "arschlch", "rekcufrehtom"}) {
            check(hits(balanced, text).isEmpty(), "balanced does not guess: " + text);
        }
        check(!hits(balanced, "motherfuckers").isEmpty() && !hits(balanced, "fucking").isEmpty() && !hits(balanced, "Arschlöcher").isEmpty(), "word endings at balanced");
        check(hits(strict, "the bastard").size() == 1, "one hit per word");
        // words split over two messages
        AtomicLong clock = new AtomicLong(1_000_000);
        ChatConfig cfg = config("en", 16, "strict");
        ChatEngine engine = new ChatEngine(() -> cfg, () -> new RuleSet(List.of()), clock::get, new NoSink());
        engine.setPacks(() -> strict);
        UUID id = UUID.randomUUID();
        check(engine.check(msg(id, "Tester", "you are a bast")).allowed(), "first half alone is fine");
        clock.addAndGet(3_000);
        ChatEngine.Verdict second = engine.check(msg(id, "Tester", "ard lol"));
        check(!second.hits().isEmpty() && second.hits().get(0).detail().contains("split over two messages"), "the split word is found: " + second.hits());
        clock.addAndGet(60_000);
        check(engine.check(msg(id, "Tester", "you are a bast")).allowed(), "again the first half");
        clock.addAndGet(30_000);
        check(engine.check(msg(id, "Tester", "ard lol")).hits().isEmpty(), "too long ago: no split");
        // a different player does not continue someone else's word
        UUID other = UUID.randomUUID();
        clock.addAndGet(60_000);
        engine.check(msg(id, "Tester", "you are a bast"));
        check(engine.check(msg(other, "Other", "ard lol")).hits().isEmpty(), "another player cannot finish the word");
    }

    private static ChatConfig config(String languages, int age, String strictness) {
        Map<String, String> v = new HashMap<>();
        v.put("preset.languages", languages);
        v.put("preset.age", String.valueOf(age));
        v.put("preset.strictness", strictness);
        v.put("spam.flood", "false");
        v.put("spam.repeat", "false");
        v.put("spam.similar", "false");
        v.put("spam.caps", "false");
        v.put("enabled", "true");
        return ChatConfig.parse(v::get);
    }

    private static ChatEngine.Msg msg(UUID id, String name, String text) {
        return new ChatEngine.Msg(id, name, text, "203.0.113.7", false, false);
    }

    // ------------------------------------------------------------------ the audience ages

    private static void ages(Map<String, PackLibrary.Pack> library) {
        // the same word, four audiences
        String[] texts = {"damn it", "you are a shithead", "send nudes", "i will dox you", "kys", "free robux", "nigger"};
        for (int age : Presets.AGES) {
            PackSet set = set("en", age, "balanced", "", "", library);
            check(set.termCount() > 150, "words are active at " + age);
            for (String text : texts) {
                List<PackSet.Found> found = hits(set, text);
                Presets.Reaction r = found.isEmpty() ? null : new Presets.Reaction(found.get(0).rule().action(), found.get(0).rule().muteMinutes());
                Presets.Reaction want = Presets.reaction(age, found.isEmpty() ? Presets.Category.MILD : found.get(0).category(), found.isEmpty() ? 1 : found.get(0).severity());
                check(found.isEmpty() || r.equals(want), "action of the matrix at " + age + " for " + text);
            }
        }
        check(hits(set("en", 18, "balanced", "", "", library), "damn it").isEmpty(), "adults: mild swearing passes");
        check(!hits(set("en", 6, "balanced", "", "", library), "damn it").isEmpty(), "children: mild swearing is stopped");
        check(!hits(set("en", 18, "balanced", "", "", library), "free robux").isEmpty(), "scams are stopped at every age");
        check(hits(set("en", 18, "balanced", "", "", library), "free robux").get(0).rule().action() == Rule.Action.BLOCK, "scams are blocked");
        check(!hits(set("en", 18, "balanced", "", "", library), "nigger").isEmpty() && hits(set("en", 18, "balanced", "", "", library), "nigger").get(0).rule().action() == Rule.Action.MUTE,
                "slurs mute at every age");
        check(hits(set("en", 18, "balanced", "hate,scam", "", library), "nigger free robux").isEmpty(), "categories can be switched off");
        check(set("en", 0, "balanced", "", "", library).isEmpty() && set("", 16, "balanced", "", "", library).isEmpty(), "no age or no language: nothing is active");
        check(set("de", 12, "balanced", "", "", library).counts().containsKey("de/strong"), "the preview counts per language and category");
        // every cell of the matrix is defined
        for (int age : Presets.AGES) {
            for (Presets.Category c : Presets.Category.values()) {
                for (int sev = 1; sev <= 3; sev++) {
                    Presets.Reaction r = Presets.reaction(age, c, sev);
                    check(r == null || r.action() != Rule.Action.MUTE || r.muteMinutes() > 0, "mute minutes " + age + " " + c + " " + sev);
                    check(!Presets.describe(r).isEmpty(), "described " + age + " " + c + " " + sev);
                }
            }
        }
    }

    // ------------------------------------------------------------------ engine: verdicts, names, own rules

    private static void engine(Map<String, PackLibrary.Pack> library) {
        AtomicLong clock = new AtomicLong(1_000_000);
        ChatConfig cfg = config("en,de", 16, "balanced");
        PackSet packs = PackSet.build(library, Presets.read(cfg));
        List<Rule> own = List.of(new Rule("own00001", Rule.Kind.WORD, "creeper", Rule.Action.BLOCK, 0, false, true));
        RuleSet ownRules = new RuleSet(own);
        List<String> online = new ArrayList<>(List.of("Assman", "Fuckboy99"));
        ChatEngine engine = new ChatEngine(() -> cfg, () -> ownRules, clock::get, new NoSink());
        engine.setPacks(() -> packs);
        engine.setNames(() -> online);
        UUID id = UUID.randomUUID();
        ChatEngine.Verdict v = engine.check(msg(id, "Tester", "you stupid shithead"));
        check(v.allowed() && v.text().contains("********") && !v.text().contains("shithead") && v.text().startsWith("you stupid"), "REPLACE censors only the word: " + v.text());
        v = engine.check(msg(id, "Tester", "a creeper is near"));
        check(!v.allowed(), "the owner's own rules still apply next to the presets");
        v = engine.check(msg(id, "Tester", "hello Assman and Fuckboy99, nice to see you"));
        check(v.allowed() && v.hits().isEmpty(), "player names are never hits: " + v.hits());
        v = engine.check(msg(id, "Fuckboy99", "Fuckboy99 here"));
        check(v.hits().isEmpty(), "the sender's own name is no hit");
        v = engine.check(msg(id, "Tester", "kill yourself"));
        check(!v.allowed() && v.newMute() != null, "a call to self-harm blocks and mutes at age 16: " + v);
        check(v.hits().get(0).detail().contains("Threats and self-harm") && v.hits().get(0).rule().startsWith("p-de-threat-"), "log entry names the pack (in several lists: the first by language code): " + v.hits().get(0));
        UUID second = UUID.randomUUID();
        v = engine.check(msg(second, "Second", "nice damn day"));
        check(v.allowed() && v.hits().isEmpty(), "mild swearing passes at 16 (severity 1 is off)");
        List<ChatEngine.Hit> dry = engine.inspect("you stupid shithead, bastard");
        check(dry.size() >= 1 && dry.get(0).detail().contains("found as \"shithead\""), "the rule tester explains: " + dry);
        // switching the preset off leaves the owner's rules alone
        ChatConfig off = config("", 0, "balanced");
        ChatEngine plain = new ChatEngine(() -> off, () -> ownRules, clock::get, new NoSink());
        plain.setPacks(() -> PackSet.build(library, Presets.read(off)));
        check(plain.check(msg(UUID.randomUUID(), "T", "shithead")).hits().isEmpty() && !plain.check(msg(UUID.randomUUID(), "T", "creeper")).allowed(), "own rules survive a preset change");
        // commands and the master switch of the word filter
        Map<String, String> values = new HashMap<>();
        values.put("preset.languages", "en");
        values.put("preset.age", "6");
        values.put("words.enabled", "false");
        ChatConfig disabled = ChatConfig.parse(values::get);
        ChatEngine quiet = new ChatEngine(() -> disabled, () -> ownRules, clock::get, new NoSink());
        quiet.setPacks(() -> PackSet.build(library, Presets.read(disabled)));
        check(quiet.check(msg(UUID.randomUUID(), "T", "shithead")).hits().isEmpty(), "the word filter switch also switches the presets off");
    }

    // ------------------------------------------------------------------ update path

    private static void update(Map<String, PackLibrary.Pack> library) throws Exception {
        Path dir = Files.createTempDirectory("dash-packs");
        try {
            int bundled = library.get("en").version();
            Files.writeString(dir.resolve("en.txt"), "version: " + (bundled + 1) + "\nlang: en\nname: Custom\n[strong:2]\nflibbertigibbet\n");
            Files.writeString(dir.resolve("de.txt"), "version: 0\nlang: de\n[strong:2]\nzzzworddd\n");
            Files.writeString(dir.resolve("fr.txt"), "this is not a pack at all\n");
            Map<String, PackLibrary.Pack> loaded = PackLibrary.load(dir);
            check(loaded.get("en").source().equals("file") && loaded.get("en").count() == 1, "a file with a higher version replaces the bundled pack");
            check(loaded.get("de").source().equals("bundled"), "a lower version is ignored");
            check(loaded.get("fr").source().equals("bundled") && loaded.get("fr").count() > 100, "a damaged file is ignored");
            check(!hits(set("en", 16, "balanced", "", "", loaded), "flibbertigibbet").isEmpty(), "the updated word is active");
            check(hits(set("en", 16, "balanced", "", "flibbertigibbet", loaded), "flibbertigibbet").isEmpty(), "own exceptions survive an update");
        } finally {
            try (var files = Files.list(dir)) {
                files.forEach(f -> f.toFile().delete());
            }
            dir.toFile().delete();
        }
    }

    // ------------------------------------------------------------------ speed

    private static void speed(Map<String, PackLibrary.Pack> library) {
        long started = System.nanoTime();
        PackSet strict = set(ALL, 16, "strict", "", "", library);
        long buildMillis = (System.nanoTime() - started) / 1_000_000L;
        check(buildMillis < 3000, "building all packs takes " + buildMillis + " ms");
        String[] samples = {
                "hey everyone, who wants to build a big castle near the spawn today? I have lots of stone and some free time after school",
                "Ich habe gestern im Nether ein Dorf gefunden und wollte fragen ob jemand Lust hat mir beim Bauen zu helfen",
                "can someone give me a stack of oak logs please, i am building a house near the lake and i ran out",
                "Привет всем, я нашёл алмазы возле деревни, приходите помогите мне их добыть пожалуйста",
        };
        for (int i = 0; i < 3000; i++) {
            hits(strict, samples[i % samples.length] + i);
        }
        int n = 30_000;
        started = System.nanoTime();
        int found = 0;
        for (int i = 0; i < n; i++) {
            found += hits(strict, samples[i % samples.length] + (i % 50)).size();
        }
        long micros = (System.nanoTime() - started) / 1000 / n;
        check(found == 0, "the speed samples are clean");
        check(micros < 100, "average cost of the strict presets with all languages per message: " + micros + " microseconds");
        System.out.println("ChatPresetsTest: " + strict.termCount() + " active words in 10 languages, build " + buildMillis + " ms, " + micros + " microseconds per message (strict)");
        // an attack text of the maximum length stays fast
        String attack = "a ".repeat(256) + "f u c k ".repeat(30);
        started = System.nanoTime();
        for (int i = 0; i < 200; i++) {
            hits(strict, attack);
        }
        long attackMicros = (System.nanoTime() - started) / 1000 / 200;
        check(attackMicros < 3000, "a hostile message costs " + attackMicros + " microseconds");
    }
}
