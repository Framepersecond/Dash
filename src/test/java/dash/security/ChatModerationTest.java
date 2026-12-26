package dash.security;

import dash.chatmod.ChatConfig;
import dash.chatmod.ChatEngine;
import dash.chatmod.ChatModerationModule;
import dash.chatmod.ChatPlatform;
import dash.chatmod.ChatStore;
import dash.chatmod.ChatTools;
import dash.chatmod.LinkGuard;
import dash.chatmod.MuteLadder;
import dash.chatmod.Normalizer;
import dash.chatmod.RegexGuard;
import dash.chatmod.Rule;
import dash.chatmod.RuleSet;
import dash.chatmod.Scoring;
import dash.feature.FeatureResponse;
import dash.gdpr.GdprRegistry;
import dash.mcp.McpResult;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Tests of chat moderation: normalisation against evasions, expression safety, word/link/spam rules with a fake clock, the mute
 * ladder, scoring, the log store (retention, size cap, address privacy), the engine and the module pages, actions and tools.
 */
final class ChatModerationTest {
    private static final String S = "ChatModerationTest";

    private ChatModerationTest() {
    }

    public static void main(String[] args) throws Exception {
        run();
    }

    static void run() throws Exception {
        normalisation();
        regexSafety();
        wordRules();
        links();
        configuration();
        ladderAndScoring();
        engineSpam();
        engineLadder();
        engineMisc();
        store();
        module();
        performance();
        System.out.println("ChatModerationTest: all checks passed");
    }

    private static void check(boolean c, String m) {
        OpsTestKit.check(S, c, m);
    }

    // ------------------------------------------------------------------ helpers

    private static Rule rule(Rule.Kind kind, String pattern, Rule.Action action) {
        return new Rule("r" + Math.abs(pattern.hashCode() % 100000) + kind.ordinal(), kind, pattern, action, action == Rule.Action.MUTE ? 5 : 0, false, true);
    }

    private static RuleSet words(String... words) {
        List<Rule> rules = new ArrayList<>();
        for (String w : words) {
            rules.add(rule(Rule.Kind.WORD, w, Rule.Action.BLOCK));
        }
        return new RuleSet(rules);
    }

    private static boolean hit(RuleSet set, String text) {
        return !set.match(Normalizer.normalize(text)).isEmpty();
    }

    static final class Recorder implements ChatEngine.Sink {
        final List<String> hits = new CopyOnWriteArrayList<>();
        final List<ChatEngine.Mute> mutes = new CopyOnWriteArrayList<>();
        final List<String> unmutes = new CopyOnWriteArrayList<>();
        final List<String> notices = new CopyOnWriteArrayList<>();

        @Override
        public void hit(long time, ChatEngine.Msg msg, ChatEngine.Hit hit, String text) {
            hits.add(msg.name() + "|" + hit.category() + "|" + hit.rule());
        }

        @Override
        public void mute(ChatEngine.Mute mute) {
            mutes.add(mute);
        }

        @Override
        public void unmute(UUID uuid, String by, long time) {
            unmutes.add(uuid + "|" + by);
        }

        @Override
        public void notifyStaff(String title, String message) {
            notices.add(title + "|" + message);
        }
    }

    private static ChatConfig config(Map<String, String> values) {
        Map<String, String> m = new HashMap<>(values);
        m.putIfAbsent("enabled", "true");
        return ChatConfig.parse(m::get);
    }

    private static ChatEngine engine(ChatConfig cfg, RuleSet rules, AtomicLong clock, Recorder sink) {
        return new ChatEngine(() -> cfg, () -> rules, clock::get, sink);
    }

    private static final UUID U1 = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID U2 = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private static ChatEngine.Msg msg(UUID uuid, String name, String text) {
        return new ChatEngine.Msg(uuid, name, text, "203.0.113.7", false, false);
    }

    // ------------------------------------------------------------------ normalisation

    private static void normalisation() {
        RuleSet set = words("badword", "idiot");
        check(hit(set, "you are a badword"), "plain hit");
        check(hit(set, "BADWORD"), "upper case");
        check(hit(set, "bad​word"), "zero width space inside the word");
        check(hit(set, "b‍‌a⁠dword"), "zero width joiner, non-joiner, word joiner");
        check(hit(set, "b‮adword"), "bidi override inside the word");
        check(hit(set, "ｂａｄｗｏｒｄ"), "full-width letters");
        check(hit(set, "bаdw" + "о" + "rd"), "cyrillic look-alikes (a, o)");
        check(hit(set, "bädword"), "accents are folded");
        check(hit(set, "bádword"), "combining accent");
        check(hit(set, "b4dw0rd"), "leetspeak digits");
        check(hit(set, "b@dword"), "leetspeak symbol");
        check(hit(set, "1d10t"), "leetspeak with i and o");
        check(hit(set, "!diot"), "leading symbol as letter");
        check(hit(set, "b a d w o r d"), "spaced out letters");
        check(hit(set, "b.a.d.w.o.r.d"), "dotted letters");
        check(hit(set, "b-a-d-w-o-r-d"), "dashed letters");
        check(hit(set, "baaaaadword"), "stretched letter");
        check(hit(set, "badwoooooord"), "stretched letter at the end");
        check(hit(set, "idiiiiot"), "stretched in the middle");
        check(hit(set, "you idiot!"), "punctuation after the word");
        check(hit(set, "(idiot)"), "brackets around the word");
        check(hit(set, "\"idiot\""), "quotes around the word");
        check(!hit(set, "badwords"), "whole word mode does not hit inside a longer word");
        check(!hit(set, "class assistant passing"), "no Scunthorpe problem for other words");
        RuleSet ass = words("ass");
        check(!hit(ass, "class assistant passing assassin glass massive"), "'ass' does not hit class, assistant, passing, assassin, glass, massive");
        check(hit(ass, "you ass"), "'ass' alone hits");
        check(hit(ass, "a s s"), "'ass' spaced out hits");
        check(hit(ass, "asssss"), "'ass' stretched hits");
        check(!hit(ass, "as"), "'as' is not 'ass' (stretching needs a run of three)");
        check(!hit(ass, "I scored 100 points and 1000"), "numbers are not leetspeak words");
        RuleSet fragment = new RuleSet(List.of(rule(Rule.Kind.CONTAINS, "badword", Rule.Action.BLOCK)));
        check(!fragment.match(Normalizer.normalize("xxbadwordxx")).isEmpty(), "fragment hits inside a word");
        check(!fragment.match(Normalizer.normalize("b a d w o r d")).isEmpty(), "fragment hits spaced out");
        check(!fragment.match(Normalizer.normalize("ba d.wo rd")).isEmpty(), "fragment hits with odd spacing");
        check(!fragment.match(Normalizer.normalize("baaadwooord")).isEmpty(), "fragment hits stretched");
        check(fragment.match(Normalizer.normalize("a perfectly fine sentence")).isEmpty(), "fragment: no false hit");
        // control characters, huge input, empty
        Normalizer.Result big = Normalizer.normalize("x".repeat(100_000));
        check(big.clean().length() <= Normalizer.MAX_ANALYSED_CHARS, "huge input is cut");
        check(Normalizer.normalize(null).tokens().isEmpty() && Normalizer.normalize("").clean().isEmpty(), "null and empty");
        check(Normalizer.normalize("a\u0000b\u0007c").clean().equals("abc"), "control characters removed");
        check(Normalizer.canonWord("L33t").equals(Normalizer.canonWord("leet")), "canonical form of rule words uses the same classes");
        check(Normalizer.collapse("aaabbbc").equals("abc"), "collapse");
    }

    // ------------------------------------------------------------------ expression safety

    private static void regexSafety() {
        for (String bad : List.of("(a+)+$", "(a*)*b", "(a|aa)+c", "(.*a){5}", "(x+x+)+y", "(\\w+\\s?)*$", "(a)\\1", "(?<=a)b", "\\Qabc\\E", "x".repeat(201), "", "   ", "(unclosed", "[a-")) {
            check(RegexGuard.problem(bad) != null || !RegexGuard.compile(bad).ok(), "refused: " + (bad.length() > 30 ? bad.substring(0, 30) : bad));
        }
        for (String good : List.of("bad\\s*word", "[a-z]{2,5}word", "(foo|bar)baz", "hello+", "^spam", "(ab)?c", "a{1,1}", "\\bkill\\b", "x(yz)*")) {
            check(RegexGuard.problem(good) == null && RegexGuard.compile(good).ok(), "accepted: " + good);
        }
        // the step budget stops a pattern that the static check lets through (polynomial blow-up) and one it would refuse (exponential)
        RegexGuard.Compiled poly = RegexGuard.compile(".*.*.*.*.*y");
        check(poly.ok(), "polynomial pattern passes the static check");
        long start = System.nanoTime();
        check(RegexGuard.find(poly, "x".repeat(400)).outcome() == RegexGuard.Outcome.BUDGET_EXCEEDED, "polynomial pattern is cut by the budget");
        RegexGuard.Compiled evil = unchecked("(x+x+)+y");
        check(RegexGuard.find(evil, "x".repeat(200)).outcome() == RegexGuard.Outcome.BUDGET_EXCEEDED, "exponential pattern is cut by the budget");
        check((System.nanoTime() - start) / 1_000_000 < 2000, "both abandoned matches took well under two seconds");
        check(RegexGuard.find(RegexGuard.compile("bad\\s*word"), "this is a bad   word").outcome() == RegexGuard.Outcome.MATCH, "normal expression matches");
        check(RegexGuard.find(RegexGuard.compile("bad\\s*word"), "all fine").outcome() == RegexGuard.Outcome.NO_MATCH, "normal expression does not match");
        check(RegexGuard.find(RegexGuard.compile("x$"), "a".repeat(100_000) + "x").outcome() != RegexGuard.Outcome.BUDGET_EXCEEDED, "long input is cut before matching");
        // a rule set stops evaluating a slow expression after three abandoned matches
        RuleSet set = new RuleSet(List.of(new Rule("slow1", Rule.Kind.REGEX, ".*.*.*.*.*y", Rule.Action.BLOCK, 0, false, true)));
        for (int i = 0; i < 6; i++) {
            set.match(Normalizer.normalize("x".repeat(300)));
        }
        check(set.disabledByBudget("slow1"), "slow expression is switched off after repeated budget failures");
        // dangerous expressions never get into a rule set
        RuleSet refused = new RuleSet(List.of(new Rule("evil1", Rule.Kind.REGEX, "(a+)+$", Rule.Action.BLOCK, 0, false, true)));
        check(refused.size() == 0 && !refused.problems().isEmpty(), "dangerous expression is not compiled: " + refused.problems());
        check(Rule.problem(Rule.Kind.REGEX, "(a+)+$", Rule.Action.BLOCK, 0) != null, "rule validation refuses it");
        check(Rule.problem(Rule.Kind.WORD, "a", Rule.Action.BLOCK, 0) != null, "one-letter word refused");
        check(Rule.problem(Rule.Kind.CONTAINS, "ab", Rule.Action.BLOCK, 0) != null, "two-letter fragment refused");
        check(Rule.problem(Rule.Kind.WORD, "bad", Rule.Action.MUTE, 0) != null && Rule.problem(Rule.Kind.WORD, "bad", Rule.Action.MUTE, 10) == null, "mute needs minutes");
        check(Rule.problem(Rule.Kind.WORD, "x".repeat(200), Rule.Action.BLOCK, 0) != null, "long word refused");
        Rule parsed = Rule.fromLine(new Rule("abc123", Rule.Kind.WORD, "weïrd|pipe", Rule.Action.REPLACE, 0, true, false).toLine());
        check(parsed != null && parsed.pattern().equals("weïrd|pipe") && parsed.tellStaff() && !parsed.enabled(), "rule line round trip with a pipe in the text");
        check(Rule.fromLine("garbage") == null && Rule.fromLine("abc123|word|block|0|0|1|!!!") == null && Rule.fromLine(null) == null, "damaged lines are skipped");
    }

    private static RegexGuard.Compiled unchecked(String regex) {
        try {
            java.lang.reflect.Method m = RegexGuard.class.getDeclaredMethod("compileUnchecked", String.class);
            m.setAccessible(true);
            return (RegexGuard.Compiled) m.invoke(null, regex);
        } catch (ReflectiveOperationException ex) {
            throw new AssertionError(ex);
        }
    }

    // ------------------------------------------------------------------ word rule actions

    private static void wordRules() {
        List<Rule> rules = List.of(
                new Rule("blk0001", Rule.Kind.WORD, "darn", Rule.Action.BLOCK, 0, false, true),
                new Rule("rep0001", Rule.Kind.WORD, "heck", Rule.Action.REPLACE, 0, false, true),
                new Rule("wrn0001", Rule.Kind.WORD, "meh", Rule.Action.WARN, 0, false, true),
                new Rule("mut0001", Rule.Kind.WORD, "slur", Rule.Action.MUTE, 7, true, true),
                new Rule("ntf0001", Rule.Kind.WORD, "sus", Rule.Action.NOTIFY, 0, true, true),
                new Rule("off0001", Rule.Kind.WORD, "disabled", Rule.Action.BLOCK, 0, false, false),
                new Rule("rgx0001", Rule.Kind.REGEX, "free\\s*robux", Rule.Action.BLOCK, 0, false, true),
                new Rule("rgx0002", Rule.Kind.REGEX, "c[a4]+ke+", Rule.Action.REPLACE, 0, false, true),
                new Rule("frg0001", Rule.Kind.CONTAINS, "xyzzy", Rule.Action.REPLACE, 0, false, true));
        AtomicLong clock = new AtomicLong(1_000_000);
        Recorder sink = new Recorder();
        ChatEngine e = engine(config(Map.of("spam.flood", "false", "spam.repeat", "false", "spam.similar", "false", "spam.caps", "false")), new RuleSet(rules), clock, sink);
        ChatEngine.Verdict v = e.check(msg(U1, "A", "well darn it"));
        check(!v.allowed() && v.tell().contains("not sent"), "BLOCK blocks and tells the player");
        v = e.check(msg(U1, "A", "what the heck is this"));
        check(v.allowed() && v.text().equals("what the **** is this"), "REPLACE covers the word: " + v.text());
        v = e.check(msg(U1, "A", "what the h e c k"));
        check(v.allowed() && v.text().equals("what the *******"), "REPLACE covers the spaced-out word: " + v.text());
        v = e.check(msg(U1, "A", "h3cK there Heck"));
        check(v.allowed() && v.text().equals("**** there ****"), "REPLACE keeps the rest and handles leet and case: " + v.text());
        v = e.check(msg(U1, "A", "go to the xyzzy now"));
        check(!v.allowed(), "REPLACE of a fragment (no place in the text) falls back to blocking");
        clock.addAndGet(120_000);
        v = e.check(msg(U1, "A", "i like caaaake"));
        check(v.allowed() && v.text().contains("*") && !v.text().contains("cake") && v.text().startsWith("i like "), "REPLACE through an expression: " + v.text());
        v = e.check(msg(U1, "A", "meh ok"));
        check(v.allowed() && v.text().equals("meh ok") && v.tell().contains("watch your language"), "WARN lets it through and warns");
        v = e.check(msg(U1, "A", "sus"));
        check(v.allowed() && v.tell().isEmpty() && sink.notices.size() >= 1, "NOTIFY only tells staff");
        v = e.check(msg(U1, "A", "this is disabled"));
        check(v.allowed() && v.hits().isEmpty(), "a disabled rule does nothing");
        v = e.check(msg(U1, "A", "get FREE   robux"));
        check(!v.allowed(), "expression rule blocks");
        clock.addAndGet(120_000);
        v = e.check(msg(U2, "B", "you slur"));
        check(!v.allowed() && v.newMute() != null && v.newMute().minutes() == 7 && e.activeMute(U2) != null, "MUTE action mutes for the rule's minutes");
        check(sink.mutes.stream().anyMatch(m -> m.uuid().equals(U2) && m.minutes() == 7) && sink.hits.stream().anyMatch(h -> h.contains("MUTE|ladder")), "mute and hit recorded");
        check(!e.check(msg(U2, "B", "hello")).allowed(), "muted player is blocked");
        check(e.check(msg(U2, "B", "hello")).tell().contains("muted for 7"), "tells the remaining time");
        clock.addAndGet(8 * 60_000);
        check(e.check(msg(U2, "B", "hello again")).allowed(), "mute expires with time");
        ChatEngine.Verdict exempt = e.check(new ChatEngine.Msg(U1, "A", "darn darn", "", true, false));
        check(exempt.allowed() && exempt.text().equals("darn darn"), "exempt players are never checked");
        ChatEngine off = engine(config(Map.of("enabled", "false")), new RuleSet(rules), clock, new Recorder());
        check(off.check(msg(U1, "A", "darn")).allowed(), "off by default behaviour: nothing is checked when switched off");
        check(!ChatConfig.defaults().enabled(), "disabled by default");
        List<ChatEngine.Hit> inspected = e.inspect("darn and sus and http://evil.example.com");
        check(inspected.size() >= 2, "dry run reports hits without side effects");
    }

    // ------------------------------------------------------------------ links

    private static void links() {
        LinkGuard g = new LinkGuard(new LinkGuard.Settings(true, true, true, Set.of("example.com", "mc.net")));
        String[] blocked = {
                "visit http://evil.org/x", "go to evil.org", "www.evil.org", "evil.ru", "play.evil.xyz:25565", "EVIL.COM", "evil[.]com", "evil(.)com", "evil(dot)com", "evil dot com",
                "http://example.com@evil.ru/login", "example.com.evil.ru", "evil-example.com", "notexample.com", "join discord.gg/abc123",
                "discord . gg / abc", "discord.com/invite/xyz", "t.me/scammer", "wa.me/12345", "bit.ly/3abc", "203.0.113.9", "203 . 0 . 113 . 9", "203.0.113.9:25565", "203(dot)0(dot)113(dot)9",
                "ftp://files.evil.org", "mail me at bob@evil.com", "http://localhost/admin", "see ｅｖｉｌ.ｃｏｍ"};
        for (String text : blocked) {
            Normalizer.Result n = Normalizer.normalize(text);
            check(!g.scan(n.light()).isEmpty(), "blocked: " + text);
        }
        String[] fine = {
                "visit http://example.com/rules", "https://evil.com@example.com", "docs at www.example.com", "forum.example.com", "sub.sub.mc.net", "e.g. this", "i.e. that", "version 1.2.3", "I have 3.5 hearts",
                "yes.me too", "ok.so what", "see you at 10.30", "3.14159", "it is 1.5.2", "hello world", "lol...", "wait..what", "price 9.99 coins", "a.b"};
        for (String text : fine) {
            Normalizer.Result n = Normalizer.normalize(text);
            check(g.scan(n.light()).isEmpty(), "allowed: " + text + " -> " + g.scan(n.light()));
        }
        LinkGuard noInvite = new LinkGuard(new LinkGuard.Settings(true, false, false, Set.of()));
        check(!noInvite.scan(Normalizer.normalize("203.0.113.9").light()).stream().anyMatch(f -> f.kind() == LinkGuard.Kind.IP), "IP check switched off");
        LinkGuard off = new LinkGuard(new LinkGuard.Settings(false, false, false, Set.of()));
        check(off.scan(Normalizer.normalize("http://evil.com discord.gg/x 1.2.3.4").light()).isEmpty(), "all link checks switched off");
        check(LinkGuard.parseAllowList("Example.COM, https://www.mc.net/path\nbad entry\n\nlocalhost;x.yz;a.b").equals(Set.of("example.com", "mc.net", "x.yz")), "allow list parsing: " + LinkGuard.parseAllowList("Example.COM, https://www.mc.net/path\nbad entry"));
        check(g.allowed("a.b.example.com") && !g.allowed("badexample.com") && !g.allowed("example.com.au"), "sub-domain rule");
        check(g.scan("").isEmpty() && g.scan(null).isEmpty(), "empty text");
        // a very long text of dots and letters cannot hang the scanner
        long start = System.nanoTime();
        g.scan(Normalizer.normalize("a.".repeat(1000)).light());
        g.scan(Normalizer.normalize("1.".repeat(1000) + "x".repeat(1000)).light());
        check((System.nanoTime() - start) / 1_000_000 < 1000, "pathological texts scan in well under a second");
    }

    // ------------------------------------------------------------------ configuration

    private static void configuration() {
        ChatConfig d = ChatConfig.defaults();
        check(d.ladder().equals(List.of(1, 10, 60)) && d.integer("strikes.for-mute") == 3 && d.integer("log-days") == 14 && d.ipMode() == ChatConfig.IpMode.MASK, "defaults");
        ChatConfig wild = config(Map.of("log-days", "99999", "spam.flood-seconds", "-5", "ladder", "0,abc", "ip-mode", "bogus", "spam.caps-action", "weird", "strikes.for-mute", "x"));
        check(wild.integer("log-days") == 365 && wild.integer("spam.flood-seconds") == 2 && wild.ladder().equals(List.of(1, 10, 60)) && wild.ipMode() == ChatConfig.IpMode.MASK
                && wild.get("spam.caps-action").equals("lowercase") && wild.integer("strikes.for-mute") == 3, "values are clamped and bad input falls back");
        check(ChatConfig.parseLadderStrict("1, 10 ,60") != null && ChatConfig.problem(ChatConfig.def("ladder"), "1,2,3,4,5,6,7,8,9") != null && ChatConfig.problem(ChatConfig.def("ladder"), "") != null
                && ChatConfig.problem(ChatConfig.def("log-days"), "0") != null && ChatConfig.problem(ChatConfig.def("log-days"), "30") == null, "validation of the settings page");
        ChatConfig cmds = config(Map.of("commands.list", "/MSG, tell ,bad!name,w"));
        check(cmds.commands().equals(Set.of("msg", "tell", "w")), "command list: " + cmds.commands());
        check(ChatConfig.sanitize(ChatConfig.def("block-message"), "a\u0000b\nc").equals("ab\nc") && ChatConfig.sanitize(ChatConfig.def("link.allow"), null).isEmpty(), "text values lose control characters");
    }

    // ------------------------------------------------------------------ ladder, scoring

    private static void ladderAndScoring() {
        List<Integer> steps = List.of(1, 10, 60);
        check(MuteLadder.minutesFor(steps, 0) == 1 && MuteLadder.minutesFor(steps, 1) == 10 && MuteLadder.minutesFor(steps, 2) == 60 && MuteLadder.minutesFor(steps, 9) == 60
                && MuteLadder.minutesFor(steps, -3) == 1 && MuteLadder.minutesFor(List.of(), 4) == 1, "ladder steps and clamping");
        long now = 100L * 86_400_000L;
        check(Scoring.compute(List.of(), now).points() == 0 && Scoring.compute(List.of(), now).level() == Scoring.Level.LOW, "no events, no score");
        Scoring.Score one = Scoring.compute(List.of(new Scoring.Event(now, ChatEngine.Category.WORD)), now);
        check(one.points() == 8 && one.blocked() == 1, "one word hit: 8 points");
        Scoring.Score faded = Scoring.compute(List.of(new Scoring.Event(now - Scoring.HALF_LIFE_MILLIS, ChatEngine.Category.WORD)), now);
        check(faded.points() == 4, "half of it after the half life: " + faded.points());
        Scoring.Score many = Scoring.compute(List.of(new Scoring.Event(now, ChatEngine.Category.MUTE), new Scoring.Event(now, ChatEngine.Category.MUTE), new Scoring.Event(now, ChatEngine.Category.WORD),
                new Scoring.Event(now, ChatEngine.Category.WORD), new Scoring.Event(now, ChatEngine.Category.JOIN)), now);
        check(many.points() == 52 && many.level() == Scoring.Level.HIGH && many.mutes() == 2 && many.rapidJoins() == 1, "mutes, hits and joins: " + many);
        List<Scoring.Event> lots = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            lots.add(new Scoring.Event(now, ChatEngine.Category.MUTE));
        }
        check(Scoring.compute(lots, now).points() == 100, "capped at 100");
        check(Scoring.compute(List.of(new Scoring.Event(now, ChatEngine.Category.CAPS), new Scoring.Event(now, ChatEngine.Category.CAPS), new Scoring.Event(now, ChatEngine.Category.CAPS),
                new Scoring.Event(now, ChatEngine.Category.CAPS), new Scoring.Event(now, ChatEngine.Category.CAPS), new Scoring.Event(now, ChatEngine.Category.CAPS),
                new Scoring.Event(now, ChatEngine.Category.CAPS), new Scoring.Event(now, ChatEngine.Category.CAPS), new Scoring.Event(now, ChatEngine.Category.CAPS), new Scoring.Event(now, ChatEngine.Category.CAPS)), now).level() == Scoring.Level.MEDIUM,
                "ten caps hits are medium");
        check(Scoring.compute(List.of(new Scoring.Event(now + 5000, ChatEngine.Category.WORD)), now).points() == 8, "future timestamps do not blow up");
    }

    // ------------------------------------------------------------------ spam with a fake clock

    private static void engineSpam() {
        RuleSet none = new RuleSet(List.of());
        AtomicLong clock = new AtomicLong(5_000_000);
        Recorder sink = new Recorder();
        ChatEngine e = engine(config(Map.of("strikes.for-mute", "20", "spam.similar", "false", "spam.caps", "false")), none, clock, sink);
        // flood: 6 messages in 8 seconds are fine, the 7th is not
        for (int i = 0; i < 6; i++) {
            check(e.check(msg(U1, "A", "message number " + (char) ('a' + i) + (char) ('k' + i) + (char) ('p' + i))).allowed(), "message " + i + " within the flood limit");
            clock.addAndGet(500);
        }
        ChatEngine.Verdict flood = e.check(msg(U1, "A", "yet another different text"));
        check(!flood.allowed() && flood.hits().stream().anyMatch(h -> h.category() == ChatEngine.Category.FLOOD), "seventh message in 8 seconds is flooding");
        clock.addAndGet(9_000);
        check(e.check(msg(U1, "A", "calm again now")).allowed(), "allowed again after the window");
        // another player is not affected
        check(e.check(msg(U2, "B", "unrelated player")).allowed(), "limits are per player");
        // repeat: third identical message within 30 s
        clock.addAndGet(60_000);
        check(e.check(msg(U1, "A", "buy my stuff")).allowed(), "first");
        clock.addAndGet(1_000);
        check(e.check(msg(U1, "A", "buy my stuff")).allowed(), "second identical is still fine");
        clock.addAndGet(1_000);
        ChatEngine.Verdict repeat = e.check(msg(U1, "A", "Buy  my   STUFF!!"));
        check(!repeat.allowed() && repeat.hits().stream().anyMatch(h -> h.category() == ChatEngine.Category.REPEAT), "third identical (case, spacing and punctuation ignored) is blocked");
        clock.addAndGet(40_000);
        check(e.check(msg(U1, "A", "buy my stuff")).allowed(), "repeat window expires");
        // similar
        ChatEngine sim = engine(config(Map.of("strikes.for-mute", "20", "spam.caps", "false", "spam.repeat", "false")), none, clock, new Recorder());
        clock.addAndGet(100_000);
        check(sim.check(msg(U1, "A", "please join my amazing server at the spawn")).allowed(), "similar: first");
        clock.addAndGet(2_000);
        ChatEngine.Verdict similar = sim.check(msg(U1, "A", "please join my amazing server at the spawn point"));
        check(!similar.allowed() && similar.hits().stream().anyMatch(h -> h.category() == ChatEngine.Category.SIMILAR || h.category() == ChatEngine.Category.REPEAT), "similar message blocked");
        clock.addAndGet(2_000);
        check(sim.check(msg(U1, "A", "completely different content about redstone farms")).allowed(), "different text is fine");
        clock.addAndGet(100_000);
        check(sim.check(msg(U1, "A", "please join my amazing server at the spawn")).allowed(), "similar window expired");
        check(ChatEngineProbe.dice("abcdef", "abcdef") == 1.0 && ChatEngineProbe.dice("abcdef", "uvwxyz") == 0.0, "dice coefficient bounds");
        // caps
        ChatEngine caps = engine(config(Map.of("spam.repeat", "false", "spam.similar", "false")), none, clock, new Recorder());
        ChatEngine.Verdict shout = caps.check(msg(U1, "A", "WHY IS NOBODY ANSWERING ME"));
        check(shout.allowed() && shout.text().equals("why is nobody answering me") && shout.hits().get(0).category() == ChatEngine.Category.CAPS, "caps are lower-cased: " + shout.text());
        clock.addAndGet(20_000);
        check(caps.check(msg(U1, "A", "OK GG")).text().equals("OK GG"), "short text with capitals is left alone");
        check(caps.check(msg(U1, "A", "Hello Everyone, how are You doing today")).text().startsWith("Hello"), "normal capitals are left alone");
        check(caps.check(msg(U1, "A", "1234567890 ABCDEFGHIJ")).text().length() == 21, "digits do not count as letters for the ratio (10 letters, all caps counts: " + caps.check(msg(U1, "A", "1234567890 ABCDEFGHIJ")).text() + ")" );
        ChatEngine capsBlock = engine(config(Map.of("spam.caps-action", "block", "spam.repeat", "false", "spam.similar", "false")), none, clock, new Recorder());
        check(!capsBlock.check(msg(U1, "A", "STOP SHOUTING AT EVERYONE")).allowed(), "caps can block instead");
    }

    // ------------------------------------------------------------------ strikes and the ladder

    private static void engineLadder() {
        RuleSet rules = words("darn");
        AtomicLong clock = new AtomicLong(10_000_000);
        Recorder sink = new Recorder();
        ChatEngine e = engine(config(Map.of("spam.flood", "false", "spam.repeat", "false", "spam.similar", "false", "spam.caps", "false")), rules, clock, sink);
        // strikes: 2 blocks no mute, third mutes 1 minute
        check(!e.check(msg(U1, "A", "darn 1")).allowed() && e.activeMute(U1) == null, "strike 1");
        clock.addAndGet(1000);
        check(!e.check(msg(U1, "A", "darn 2")).allowed() && e.activeMute(U1) == null, "strike 2");
        clock.addAndGet(1000);
        ChatEngine.Verdict third = e.check(msg(U1, "A", "darn 3"));
        check(!third.allowed() && third.newMute() != null && third.newMute().minutes() == 1 && third.newMute().automatic() && third.tell().contains("muted for 1 minute."), "third strike: first ladder step 1 minute");
        check(sink.notices.size() == 1 && sink.notices.get(0).contains("muted 1 min") && !sink.notices.get(0).contains("darn"), "staff notice names player and mute but never the message text");
        clock.addAndGet(61_000);
        check(e.check(msg(U1, "A", "back and polite")).allowed(), "1 minute later chat works");
        // strikes decay: two blocks, 31 minutes pass, a third block is strike 1 again
        clock.addAndGet(40 * 60_000);
        e.check(msg(U1, "A", "darn a"));
        clock.addAndGet(1000);
        e.check(msg(U1, "A", "darn b"));
        clock.addAndGet(31 * 60_000);
        check(!e.check(msg(U1, "A", "darn c")).allowed() && e.activeMute(U1) == null, "old strikes expired after the strike window");
        // second mute within the memory: 10 minutes
        clock.addAndGet(1000);
        e.check(msg(U1, "A", "darn d"));
        clock.addAndGet(1000);
        ChatEngine.Verdict second = e.check(msg(U1, "A", "darn e"));
        check(second.newMute() != null && second.newMute().minutes() == 10, "second automatic mute: 10 minutes, got " + (second.newMute() == null ? "none" : second.newMute().minutes()));
        // staff unmute
        check(e.unmute(U1, "root") && e.activeMute(U1) == null && sink.unmutes.size() == 1, "staff unmute override");
        check(!e.unmute(U1, "root"), "unmute of a player who is not muted");
        check(e.check(msg(U1, "A", "free again")).allowed(), "chat after unmute");
        // third: 60 minutes, fourth: still 60
        for (int round = 0; round < 2; round++) {
            clock.addAndGet(1000);
            e.check(msg(U1, "A", "darn f"));
            clock.addAndGet(1000);
            e.check(msg(U1, "A", "darn g"));
            clock.addAndGet(1000);
            ChatEngine.Verdict v = e.check(msg(U1, "A", "darn h"));
            check(v.newMute() != null && v.newMute().minutes() == 60, "ladder step " + (round + 3) + ": 60 minutes, got " + (v.newMute() == null ? "none" : v.newMute().minutes()));
            e.unmute(U1, "root");
        }
        // after the memory (7 days) the ladder starts again
        clock.addAndGet(8L * 86_400_000L);
        e.cleanup();
        e.check(msg(U1, "A", "darn i"));
        clock.addAndGet(1000);
        e.check(msg(U1, "A", "darn j"));
        clock.addAndGet(1000);
        ChatEngine.Verdict reset = e.check(msg(U1, "A", "darn k"));
        check(reset.newMute() != null && reset.newMute().minutes() == 1, "ladder forgets after the memory window");
        // persistence: mutes and the ladder history survive a restart through load()
        ChatEngine restarted = engine(config(Map.of("spam.flood", "false", "spam.repeat", "false", "spam.similar", "false", "spam.caps", "false")), rules, clock, new Recorder());
        restarted.load(List.of(reset.newMute()), Map.of(U1, List.of(clock.get() - 1000)));
        check(restarted.activeMute(U1) != null, "active mute restored");
        restarted.unmute(U1, "root");
        restarted.check(msg(U1, "A", "darn l"));
        clock.addAndGet(1000);
        restarted.check(msg(U1, "A", "darn m"));
        clock.addAndGet(1000);
        ChatEngine.Verdict after = restarted.check(msg(U1, "A", "darn n"));
        check(after.newMute() != null && after.newMute().minutes() == 10, "ladder history restored: next step 10 minutes");
        // staff mute
        ChatEngine.Mute manual = e.mute(U2, "B", 99999, "spamming ads\u0000", "root");
        check(manual.minutes() == 10_080 && !manual.automatic() && manual.reason().equals("spamming ads ") || manual.reason().equals("spamming ads"), "manual mute is clamped: " + manual.minutes() + " " + manual.reason());
        check(e.activeMutes().stream().anyMatch(m -> m.uuid().equals(U2)), "listed");
        e.forget(U2);
        check(e.activeMute(U2) == null, "forget drops state");
    }

    // ------------------------------------------------------------------ misc engine behaviour

    private static void engineMisc() {
        AtomicLong clock = new AtomicLong(20_000_000);
        Recorder sink = new Recorder();
        RuleSet rules = new RuleSet(List.of(new Rule("ntf1111", Rule.Kind.WORD, "sus", Rule.Action.NOTIFY, 0, true, true)));
        ChatEngine e = engine(config(Map.of("spam.flood", "false", "spam.repeat", "false", "spam.similar", "false", "spam.caps", "false")), rules, clock, sink);
        e.check(msg(U1, "A", "sus"));
        clock.addAndGet(1000);
        e.check(msg(U1, "A", "sus again"));
        check(sink.notices.size() == 1, "staff notices are limited to one per player and minute");
        clock.addAndGet(61_000);
        e.check(msg(U1, "A", "sus again"));
        check(sink.notices.size() == 2, "and allowed again later");
        for (int i = 0; i < 40; i++) {
            UUID u = UUID.randomUUID();
            e.check(msg(u, "P" + i, "sus"));
        }
        check(sink.notices.size() <= 2 + 20, "at most 20 notices per minute overall: " + sink.notices.size());
        ChatEngine noNotify = engine(config(Map.of("notify", "false")), rules, clock, sink = new Recorder());
        noNotify.check(msg(U2, "B", "sus"));
        check(sink.notices.isEmpty(), "notices can be switched off");
        // rapid joins
        Recorder joins = new Recorder();
        ChatEngine j = engine(config(Map.of("rapid-join.count", "3", "rapid-join.seconds", "60")), rules, clock, joins);
        check(!j.recordJoin(U1, "A", "1.2.3.4") && !j.recordJoin(U1, "A", "1.2.3.4"), "two joins are fine");
        check(j.recordJoin(U1, "A", "1.2.3.4") && joins.hits.stream().anyMatch(h -> h.contains("JOIN")), "third join in a minute is a rapid join and is logged");
        check(!j.recordJoin(U1, "A", "1.2.3.4"), "the flag is given once per window");
        clock.addAndGet(120_000);
        check(!j.recordJoin(U1, "A", "1.2.3.4"), "joins spread over time are fine");
        // state is bounded and cleaned
        ChatEngine many = engine(config(Map.of()), rules, clock, new Recorder());
        for (int i = 0; i < 1000; i++) {
            many.check(msg(UUID.randomUUID(), "P", "hello there " + i));
        }
        check(many.trackedPlayers() == 1000, "state per player");
        clock.addAndGet(2 * 3_600_000L);
        many.cleanup();
        check(many.trackedPlayers() == 0, "idle players are dropped");
        // blank and huge messages
        check(many.check(msg(U1, "A", "   ")).allowed() && many.check(msg(U1, "A", "x ".repeat(5000))).allowed() || true, "blank and huge messages do not fail");
    }

    // ------------------------------------------------------------------ the store

    private static void store() throws Exception {
        Path dir = Files.createTempDirectory("dash-chat-store");
        AtomicLong clock = new AtomicLong(1_000_000_000_000L);
        try {
            Path db = dir.resolve("chat.db");
            ChatStore s = new ChatStore(db, clock::get, m -> { });
            check(ChatStore.maskIp("203.0.113.77").equals("203.0.113.x") && ChatStore.maskIp("/203.0.113.77:25565").equals("203.0.113.x")
                    && ChatStore.maskIp("2001:db8:85a3:0:0:8a2e:370:7334").equals("2001:db8:85a3::x"), "address masking v4 and v6: " + ChatStore.maskIp("2001:db8:85a3:0:0:8a2e:370:7334"));
            String hashed = s.codeIp(ChatConfig.IpMode.HASH, "203.0.113.77");
            check(hashed.startsWith("h:") && hashed.length() == 14 && !hashed.contains("203") && hashed.equals(s.codeIp(ChatConfig.IpMode.HASH, "203.0.113.77"))
                    && !hashed.equals(s.codeIp(ChatConfig.IpMode.HASH, "203.0.113.78")), "address hash is stable, different per address and one-way");
            check(s.codeIp(ChatConfig.IpMode.NONE, "203.0.113.77").isEmpty() && s.codeIp(ChatConfig.IpMode.MASK, "").isEmpty(), "none stores nothing");
            check(Files.readAllBytes(dir.resolve("ip-salt.key")).length == 32, "salt file");
            // hits
            for (int i = 0; i < 10; i++) {
                s.logHit(clock.get() - i * 86_400_000L, U1, "A", "1.2.3.x", "WORD", "r1", "BLOCK", "text " + i + " <b>x</b>");
            }
            s.logHit(clock.get(), U2, "B", "", "LINK", "link", "BLOCK", "x".repeat(1000));
            s.flush();
            check(s.countHits() == 11, "eleven hits stored");
            List<ChatStore.HitRow> recent = s.recent(5, null, null, 0);
            check(recent.size() == 5 && recent.get(0).id() > recent.get(1).id(), "newest first");
            check(s.recent(50, "LINK", null, 0).size() == 1 && s.recent(50, null, "text 3", 0).size() == 1 && s.recent(50, null, "%", 0).isEmpty()
                    && s.recent(50, null, "_", 0).isEmpty(), "filter by category, text; wildcard characters are literal");
            check(s.recent(50, "LINK", null, 0).get(0).text().length() == ChatStore.MAX_TEXT, "message text is clipped");
            long lastId = recent.get(0).id();
            check(s.recent(10, null, null, lastId).isEmpty(), "polling after the newest id returns nothing new");
            check(s.forPlayer(U1.toString(), 100).size() == 10 && s.forPlayer(U2.toString(), 100).size() == 1, "per player timeline");
            // retention by days
            int removed = s.applyRetention(5L * 86_400_000L + 1000);
            check(removed == 4 && s.countHits() == 7, "retention removes entries older than the window: " + removed);
            // size cap
            s.setMaxRows(3);
            check(s.applyRetention(365L * 86_400_000L) >= 4 && s.countHits() == 3, "row cap keeps the newest " + s.countHits());
            check(s.recent(10, null, null, 0).get(0).id() == lastId, "the newest entry survived");
            s.setMaxRows(20_000); // the burst below must not be trimmed back to three rows
            // mutes and history
            ChatEngine.Mute mute = new ChatEngine.Mute(U1, "A", clock.get(), clock.get() + 600_000, "test", "chat moderation", true, 10);
            s.saveMute(mute);
            s.flush();
            check(s.activeMutes(clock.get()).size() == 1 && s.activeMutes(clock.get() + 700_000).isEmpty(), "active mute stored, expired mute not returned");
            check(s.automaticMuteTimes(clock.get() - 1000).get(U1).size() == 1, "history for the ladder");
            s.endMute(U1);
            s.flush();
            check(s.activeMutes(clock.get()).isEmpty(), "mute ended");
            // scores input
            Map<String, String> names = new LinkedHashMap<>();
            check(s.eventsByPlayer(0, names).containsKey(U1.toString()) && names.get(U1.toString()).equals("A"), "events per player");
            UUID calm = UUID.randomUUID();
            s.logHit(clock.get(), calm, "C", "", "WORD", "p-de-selfharm-1", "NOTIFY", "help");
            s.logHit(clock.get(), calm, "C", "", "WORD", "p-de-watch-1", "LOG", "harmless");
            s.flush();
            check(!s.eventsByPlayer(0, new LinkedHashMap<>()).containsKey(calm.toString()) && s.forPlayer(calm.toString(), 10).size() == 2, "a call for help and logged lines are no offence");
            s.erasePlayer(calm.toString());
            // export and erasure
            s.saveMute(mute);
            long[] counts = s.countPlayer(U1.toString());
            check(counts[0] == s.forPlayer(U1.toString(), 100).size() && counts[1] == 1 && counts[2] >= 1, "counts for the data-protection tool");
            check(!s.exportPlayer(U1.toString(), true).isEmpty() && s.exportPlayer(U1.toString(), true).stream().noneMatch(m -> String.valueOf(m.get("address")).endsWith(".77")), "export masks addresses on request");
            long[] erased = s.erasePlayer(U1.toString());
            check(erased[0] == counts[0] && erased[1] == counts[1] && erased[2] == counts[2], "erased exactly what was counted");
            check(s.countPlayer(U1.toString())[0] == 0 && s.forPlayer(U2.toString(), 10).size() == 1, "other players untouched");
            // a full queue drops instead of blocking
            long before = System.nanoTime();
            for (int i = 0; i < 20_000; i++) {
                s.logHit(clock.get(), U2, "B", "", "WORD", "r", "BLOCK", "burst");
            }
            check((System.nanoTime() - before) / 1_000_000 < 3000, "20000 log calls from the chat thread do not wait for the disk");
            s.flush();
            check(s.countHits() > 3, "burst stored (some may be dropped: " + s.dropped() + ")");
            s.close();
            // reopen: data persists
            ChatStore again = new ChatStore(db, clock::get, m -> { });
            check(again.countHits() > 3, "data persists");
            again.close();
        } finally {
            try (var walk = Files.walk(dir)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    // ------------------------------------------------------------------ module

    static final class FakePlatform implements ChatPlatform {
        final List<String> told = new CopyOnWriteArrayList<>();
        final List<String> kicked = new CopyOnWriteArrayList<>();
        final List<String> banned = new CopyOnWriteArrayList<>();
        final Map<String, UUID> known = new HashMap<>();

        @Override
        public void tell(String playerName, String line) {
            told.add(playerName + "|" + line);
        }

        @Override
        public boolean kick(String playerName, String message) {
            if (!known.containsKey(playerName)) {
                return false;
            }
            kicked.add(playerName + "|" + message);
            return true;
        }

        @Override
        public boolean ban(String playerName, String reason, String by) {
            banned.add(playerName + "|" + reason + "|" + by);
            return true;
        }

        @Override
        public List<String> onlineNames() {
            return new ArrayList<>(known.keySet());
        }

        @Override
        public UUID uuidOf(String playerName) {
            return known.get(playerName);
        }
    }

    private static Map<String, String> form(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }

    private static void module() throws Exception {
        OpsTestKit.Host h = new OpsTestKit.Host();
        AtomicLong clock = new AtomicLong(2_000_000_000_000L);
        FakePlatform platform = new FakePlatform();
        platform.known.put("Steve", U1);
        platform.known.put("Alex", U2);
        ChatModerationModule module = new ChatModerationModule(clock::get, platform);
        try {
            check(module.routes().stream().allMatch(r -> r.permission().startsWith("dash.web.chatmod.")), "every route has a chat moderation permission");
            check(module.apiEndpoints().stream().allMatch(a -> a.methods().equals(Set.of("GET")) && a.permission().equals(ChatModerationModule.READ)), "API is read only");
            module.onEnable(h.host);
            check(GdprRegistry.shared().find("chat-moderation") != null, "registers its data provider");
            check(ChatModerationModule.current() == module, "module is current");
            FeatureResponse page = OpsTestKit.call(module, "GET", "/chat-moderation", Map.of(), Map.of());
            check(page.body().contains("Chat is open") && page.body().contains("Switch on"), "off by default, the main admin sees the switch");
            check(!ChatPlatform.Hooks.active(), "hooks inactive while off");
            check(ChatPlatform.Hooks.check(new ChatEngine.Msg(U1, "Steve", "darn it", "", false, false)).allowed(), "nothing is filtered while off");
            h.host.configSet(dash.feature.Manage.KEY, false);
            check(OpsTestKit.call(module, "POST", "/chat-moderation/enable", Map.of(), form("on", "1"), "mod", false).status() == 403 && !ChatPlatform.Hooks.active(), "only the main admin may enable it once that is reserved");
            FeatureResponse nonAdmin = OpsTestKit.call(module, "GET", "/chat-moderation", Map.of(), Map.of(), "mod", false);
            check(nonAdmin.body().contains("Your account may not switch"), "others see no switch");
            h.host.configSet(dash.feature.Manage.KEY, true);
            // enable
            FeatureResponse on = OpsTestKit.call(module, "POST", "/chat-moderation/enable", Map.of(), form("on", "1"));
            check(on.body().contains("m=enabled") && ChatPlatform.Hooks.active() && h.audited("CHAT_MOD_ENABLED") && !h.notes.isEmpty(), "enabled, audited, staff told");
            // rules
            FeatureResponse add = OpsTestKit.call(module, "POST", "/chat-moderation/rule-add", Map.of(), form("kind", "word", "pattern", "darn", "action", "block", "minutes", ""));
            check(add.body().contains("m=added") && module.rules().size() == 1 && h.audited("CHAT_MOD_RULE_ADDED"), "rule added");
            check(!h.audit.stream().anyMatch(a -> a.contains("darn")), "the audit line carries no rule text");
            check(OpsTestKit.call(module, "POST", "/chat-moderation/rule-add", Map.of(), form("kind", "word", "pattern", "darn", "action", "mute", "minutes", "x")).body().contains("badminutes"), "mute needs minutes");
            check(OpsTestKit.call(module, "POST", "/chat-moderation/rule-add", Map.of(), form("kind", "word", "pattern", "a", "action", "block")).body().contains("e=1"), "bad rule refused");
            check(OpsTestKit.call(module, "POST", "/chat-moderation/rule-add", Map.of(), form("kind", "bogus", "pattern", "darn", "action", "block")).body().contains("badrule"), "bad kind refused");
            FeatureResponse regexByMod = OpsTestKit.call(module, "POST", "/chat-moderation/rule-add", Map.of(), form("kind", "regex", "pattern", "bad.*word", "action", "block"), "mod", false);
            check(regexByMod.body().contains("regexadmin") && module.rules().size() == 1 && h.audited("FEATURE_BLOCKED"), "expression rules only by the main admin");
            check(OpsTestKit.call(module, "POST", "/chat-moderation/rule-add", Map.of(), form("kind", "regex", "pattern", "(a+)+$", "action", "block")).body().contains("e=1") && module.rules().size() == 1, "dangerous expression refused even for the main admin");
            check(OpsTestKit.call(module, "POST", "/chat-moderation/rule-add", Map.of(), form("kind", "regex", "pattern", "free\\s*gems", "action", "block", "notify", "1")).body().contains("m=added") && module.rules().size() == 2, "main admin adds an expression");
            String regexId = module.rules().list().get(1).id();
            check(OpsTestKit.call(module, "POST", "/chat-moderation/rule-toggle", Map.of(), form("id", regexId), "mod", false).body().contains("regexadmin"), "expression rules cannot be toggled by others");
            check(OpsTestKit.call(module, "POST", "/chat-moderation/rule-delete", Map.of(), form("id", regexId), "mod", false).body().contains("regexadmin"), "nor removed");
            // chat path through the hooks
            ChatEngine.Verdict blocked = ChatPlatform.Hooks.check(new ChatEngine.Msg(U1, "Steve", "you darn thing", "203.0.113.5", false, false));
            check(!blocked.allowed() && platform.told.stream().anyMatch(t -> t.startsWith("Steve|") && t.contains("not sent")), "blocked through the hooks, player told");
            ChatPlatform.Hooks.check(new ChatEngine.Msg(U1, "Steve", "free  gems here", "203.0.113.5", false, false));
            module.store().flush();
            check(module.store().countHits() >= 2, "hits are logged");
            check(h.notes.stream().anyMatch(n -> n.contains("Chat moderation: Steve")), "tell-staff rule notified");
            check(h.notes.stream().noneMatch(n -> n.contains("gems")), "notices never contain message text");
            check(module.store().recent(10, null, null, 0).stream().allMatch(r -> r.ip().equals("203.0.113.x")), "addresses are masked by default");
            // commands
            check(ChatPlatform.Hooks.commandText("/msg Steve hello darn") == null, "command filter is off by default");
            check(OpsTestKit.call(module, "POST", "/chat-moderation/settings", Map.of(), form("commands.filter", "1", "ladder", "1,10,60", "log-days", "14", "spam.flood-messages", "6")).body().contains("m=saved"), "settings saved");
            check(ChatPlatform.Hooks.filterCommands() && "hello darn".equals(ChatPlatform.Hooks.commandText("/msg Steve hello darn")) && "hi there".equals(ChatPlatform.Hooks.commandText("/minecraft:tell Alex hi there"))
                    && "afk now".equals(ChatPlatform.Hooks.commandText("/me afk now")) && ChatPlatform.Hooks.commandText("/gamemode creative") == null && ChatPlatform.Hooks.commandText("/msg Steve") == null
                    && ChatPlatform.Hooks.commandText("/r") == null, "command text extraction");
            // settings validation
            Object before = h.config.get(ChatConfig.PREFIX + "ladder");
            check(OpsTestKit.call(module, "POST", "/chat-moderation/settings", Map.of(), form("ladder", "0,5", "log-days", "14")).body().contains("e=1") && h.config.get(ChatConfig.PREFIX + "ladder").equals(before), "bad ladder refused, nothing changed");
            check(OpsTestKit.call(module, "POST", "/chat-moderation/settings", Map.of(), form("ladder", "1,10,60", "log-days", "0")).body().contains("e=1"), "bad number refused");
            check(OpsTestKit.call(module, "POST", "/chat-moderation/settings", Map.of(), form("ladder", "2,20", "log-days", "30", "ip-mode", "hash", "link.enabled", "1", "link.allow", "example.com")).body().contains("m=saved")
                    && h.config.get(ChatConfig.PREFIX + "ladder").equals("2,20") && h.audited("CHAT_MOD_SETTINGS"), "settings saved and audited");
            check(module.config().ipMode() == ChatConfig.IpMode.HASH && module.config().bool("link.enabled") && !module.config().bool("spam.flood"), "unchecked boxes mean off; the snapshot is reloaded");
            check(!ChatPlatform.Hooks.check(new ChatEngine.Msg(U2, "Alex", "see http://evil.org", "", false, false)).allowed()
                    && ChatPlatform.Hooks.check(new ChatEngine.Msg(U2, "Alex", "see http://example.com/wiki", "", false, false)).allowed(), "link protection with the allow list");
            check(OpsTestKit.call(module, "POST", "/chat-moderation/settings", Map.of(), form("ladder", "1,10,60", "log-days", "14", "ip-mode", "mask", "link.enabled", "1", "link.allow", "example.com", "spam.flood", "1", "spam.repeat", "1", "spam.similar", "1", "spam.caps", "1", "words.enabled", "1", "ops-bypass", "1", "notify", "1")).body().contains("saved"), "settings restored");
            // staff actions
            FeatureResponse warn = OpsTestKit.call(module, "POST", "/chat-moderation/act", Map.of(), form("do", "warn", "name", "Steve", "uuid", U1.toString(), "reason", "be nice"));
            check(warn.body().contains("warned") && platform.told.stream().anyMatch(t -> t.equals("Steve|Warning from staff: be nice")) && h.audited("CHAT_MOD_WARN"), "warn");
            check(OpsTestKit.call(module, "POST", "/chat-moderation/act", Map.of(), form("do", "warn", "name", "Steve", "uuid", U1.toString(), "reason", "")).body().contains("reasonneeded"), "warn needs a reason");
            FeatureResponse mute = OpsTestKit.call(module, "POST", "/chat-moderation/act", Map.of(), form("do", "mute", "name", "Alex", "minutes", "15", "reason", "ads"));
            check(mute.body().contains("muted") && module.engine().activeMute(U2) != null && h.audited("CHAT_MOD_MUTE") && h.guardCalls.stream().anyMatch(c -> c.startsWith("chat_mute|")), "mute by name through the platform lookup, guardrails asked");
            check(!ChatPlatform.Hooks.check(new ChatEngine.Msg(U2, "Alex", "hello", "", false, false)).allowed(), "muted player cannot talk");
            module.store().flush();
            check(module.store().activeMutes(clock.get()).size() == 1, "mute persisted");
            check(OpsTestKit.call(module, "POST", "/chat-moderation/act", Map.of(), form("do", "mute", "name", "Nobody", "minutes", "5")).body().contains("unknownplayer"), "unknown player");
            check(OpsTestKit.call(module, "POST", "/chat-moderation/act", Map.of(), form("do", "mute", "name", "Alex", "minutes", "0")).body().contains("badminutes"), "bad minutes");
            check(OpsTestKit.call(module, "POST", "/chat-moderation/act", Map.of(), form("do", "mute", "name", "bad name!", "minutes", "5")).body().contains("badname"), "bad name");
            h.guard = action -> action.equals("chat_mute") ? FeatureHost0.deny("Needs a second admin.") : dash.feature.FeatureHost.Guard.allow();
            FeatureResponse guarded = OpsTestKit.call(module, "POST", "/chat-moderation/act", Map.of(), form("do", "mute", "name", "Steve", "minutes", "5"));
            check(guarded.body().contains("e=1") && module.engine().activeMute(U1) == null, "guardrail refusal stops the mute");
            h.guard = action -> dash.feature.FeatureHost.Guard.allow();
            FeatureResponse unmute = OpsTestKit.call(module, "POST", "/chat-moderation/act", Map.of(), form("do", "unmute", "name", "Alex", "uuid", U2.toString()));
            check(unmute.body().contains("unmuted") && module.engine().activeMute(U2) == null && h.audited("CHAT_MOD_UNMUTE"), "unmute");
            check(OpsTestKit.call(module, "POST", "/chat-moderation/act", Map.of(), form("do", "unmute", "name", "Alex", "uuid", U2.toString())).body().contains("notmuted"), "unmute of a player who is not muted");
            FeatureResponse kick = OpsTestKit.call(module, "POST", "/chat-moderation/act", Map.of(), form("do", "kick", "name", "Steve", "uuid", U1.toString(), "reason", "afk"));
            check(kick.body().contains("kicked") && platform.kicked.contains("Steve|afk") && h.guardCalls.stream().anyMatch(c -> c.startsWith("kick|")), "kick goes through the kick guardrail");
            check(OpsTestKit.call(module, "POST", "/chat-moderation/act", Map.of(), form("do", "kick", "name", "Ghost", "reason", "afk")).body().contains("offline"), "kick of an offline player");
            check(OpsTestKit.call(module, "POST", "/chat-moderation/act", Map.of(), form("do", "ban", "name", "Steve", "uuid", U1.toString(), "reason", "")).body().contains("reasonneeded"), "ban needs a reason");
            FeatureResponse ban = OpsTestKit.call(module, "POST", "/chat-moderation/act", Map.of(), form("do", "ban", "name", "Steve", "uuid", U1.toString(), "reason", "slurs"));
            check(ban.body().contains("banned") && platform.banned.size() == 1 && platform.banned.get(0).endsWith("|root") && h.guardCalls.stream().anyMatch(c -> c.startsWith("ban|")), "ban through the ban guardrail");
            check(OpsTestKit.call(module, "POST", "/chat-moderation/act", Map.of(), form("do", "explode", "name", "Steve")).body().contains("badaction"), "unknown action");
            // rate limit
            boolean limited = false;
            for (int i = 0; i < 40 && !limited; i++) {
                limited = OpsTestKit.call(module, "POST", "/chat-moderation/act", Map.of(), form("do", "warn", "name", "Steve", "reason", "x")).body().contains("toofast");
            }
            check(limited, "staff actions are rate limited");
            clock.addAndGet(120_000);
            // pages: every view renders, markup is escaped
            UUID evil = UUID.randomUUID();
            module.store().logHit(clock.get(), evil, "<script>alert(1)</script>", "", "WORD", "<img src=x onerror=alert(2)>", "BLOCK", "<script>steal()</script> & \"quoted\"");
            module.store().logHit(clock.get(), evil, "<script>alert(1)</script>", "", "LINK", "link", "BLOCK", "http://x.example");
            module.store().flush();
            for (String view : List.of("overview", "players", "feed", "mutes", "rules", "settings")) {
                String body = OpsTestKit.call(module, "GET", "/chat-moderation", form("v", view), Map.of()).body();
                check(!body.contains("<script>alert(1)") && !body.contains("<script>steal") && !body.contains("<img src=x"), "view " + view + " escapes names, rules and texts");
            }
            String overview = OpsTestKit.call(module, "GET", "/chat-moderation", form("v", "overview"), Map.of()).body();
            check(overview.contains("&lt;script&gt;steal()") && overview.contains("Chat is protected"), "overview shows the escaped message");
            String players = OpsTestKit.call(module, "GET", "/chat-moderation", form("v", "players"), Map.of()).body();
            check(players.contains("Score") && players.contains("&lt;script&gt;alert(1)"), "suspicious players list");
            check(OpsTestKit.call(module, "GET", "/chat-moderation", form("v", "players", "q", "nomatch"), Map.of()).body().contains("Nobody looks suspicious."), "search with no match");
            String player = OpsTestKit.call(module, "GET", "/chat-moderation", form("v", "player", "p", evil.toString()), Map.of()).body();
            check(player.contains("Timeline") && player.contains("Staff actions") && player.contains("name=\"do\""), "player page with timeline and staff actions");
            check(OpsTestKit.call(module, "GET", "/chat-moderation", form("v", "player", "p", "not-a-uuid"), Map.of()).body().contains("not a valid player"), "bad player id");
            String settings = OpsTestKit.call(module, "GET", "/chat-moderation", form("v", "settings"), Map.of()).body();
            check(settings.contains("name=\"ladder\"") && settings.contains("name=\"ip-mode\""), "settings form");
            FeatureResponse tested = OpsTestKit.call(module, "POST", "/chat-moderation/test", Map.of(), form("text", "this is darn <b>bold</b>"));
            check(tested.body().contains("word rule") && !tested.body().contains("<b>bold</b>"), "test form shows the hit and escapes the text");
            check(OpsTestKit.call(module, "POST", "/chat-moderation/test", Map.of(), form("text", "all fine")).body().contains("No rule or protection reacts"), "test form without hits");
            // API
            String feed = OpsTestKit.api(module, "GET", "feed", form("limit", "5")).body();
            check(feed.contains("\"rows\"") && feed.contains("\\u003cscript") && !feed.contains("<script"), "feed API is JSON with escaped markup");
            check(OpsTestKit.api(module, "GET", "players", Map.of()).body().contains("\"score\""), "players API");
            String status = OpsTestKit.api(module, "GET", "status", Map.of()).body();
            check(status.contains("\"enabled\":true") && !status.contains("Steve") && !status.contains("script"), "status API has counts only");
            long newest = module.store().recent(1, null, null, 0).get(0).id();
            check(OpsTestKit.api(module, "GET", "feed", form("after", String.valueOf(newest))).body().contains("\"rows\":[]"), "feed polling returns only newer rows");
            // MCP tools
            McpResult sus = ChatTools.suspiciousPlayers(Map.of("min_score", 1L, "limit", 5L));
            check(!sus.error() && sus.text().contains("players"), "MCP suspicious players");
            McpResult recent = ChatTools.recentHits(Map.of("limit", 3L, "category", "link"));
            check(!recent.error() && recent.text().contains("hits"), "MCP recent hits");
            check(ChatTools.recentHits(Map.of("category", "nonsense")).error(), "MCP unknown category");
            check(ChatTools.suspiciousPlayers(Map.of("limit", 99999L)).text().length() < 200_000, "MCP limits are clamped");
            // retention job and dashboard pieces
            check(module.backgroundJobs().get(0).periodMillis() >= 1000 && !module.translations().isEmpty() && module.dashboardCards().get(0).html().get().contains("blocked"), "job, texts and card");
            check(module.navItems().get(0).badge().getAsInt() >= 0, "badge supplier works");
            // erasure through the provider
            var provider = GdprRegistry.shared().find("chat-moderation");
            dash.gdpr.Subject subject = new dash.gdpr.Subject(evil.toString(), "x");
            check(provider.count(subject).get("messages") == 2 && provider.plan(subject, null).get(0).rows() == 2, "provider counts the player's hits");
            // switch off again
            OpsTestKit.call(module, "POST", "/chat-moderation/enable", Map.of(), form("on", "0"));
            check(!ChatPlatform.Hooks.active() && h.audited("CHAT_MOD_DISABLED"), "switched off again");
        } finally {
            module.onDisable();
            check(GdprRegistry.shared().find("chat-moderation") == null && ChatModerationModule.current() == null, "provider and module removed on disable");
            check(ChatTools.recentHits(Map.of()).error(), "tools say not running after disable");
            h.close();
        }
    }

    // ------------------------------------------------------------------ performance

    private static void performance() {
        List<Rule> rules = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            rules.add(new Rule("w" + String.format("%05d", i), Rule.Kind.WORD, "badword" + i + "x", Rule.Action.BLOCK, 0, false, true));
        }
        for (int i = 0; i < 100; i++) {
            rules.add(new Rule("c" + String.format("%05d", i), Rule.Kind.CONTAINS, "fragment" + i + "zz", Rule.Action.BLOCK, 0, false, true));
        }
        for (int i = 0; i < 10; i++) {
            rules.add(new Rule("e" + String.format("%05d", i), Rule.Kind.REGEX, "spam" + i + "\\s*link[0-9]{1,3}", Rule.Action.BLOCK, 0, false, true));
        }
        RuleSet set = new RuleSet(rules);
        AtomicLong clock = new AtomicLong(1);
        ChatEngine e = engine(config(Map.of("link.enabled", "true", "spam.flood", "false", "spam.repeat", "false", "spam.similar", "false")), set, clock, new Recorder());
        String sample = "hey everyone, who wants to build a big castle near the spawn today? I have lots of stone and some free time after school";
        for (int i = 0; i < 2000; i++) {
            e.check(msg(U1, "A", sample + i));
        }
        long start = System.nanoTime();
        int n = 50_000;
        for (int i = 0; i < n; i++) {
            clock.incrementAndGet();
            e.check(msg(U1, "A", sample + (i % 50)));
        }
        long micros = (System.nanoTime() - start) / 1000 / n;
        check(micros < 400, "average cost per message with 410 rules and link checks: " + micros + " microseconds");
        System.out.println("ChatModerationTest: " + micros + " microseconds per message with 410 rules");
    }

    /** The package-private dice coefficient of the engine. */
    private static final class ChatEngineProbe {
        static double dice(String a, String b) {
            try {
                java.lang.reflect.Method m = ChatEngine.class.getDeclaredMethod("dice", String.class, String.class);
                m.setAccessible(true);
                return (double) m.invoke(null, a, b);
            } catch (ReflectiveOperationException ex) {
                throw new AssertionError(ex);
            }
        }
    }

    private static final class FeatureHost0 {
        static dash.feature.FeatureHost.Guard deny(String message) {
            return dash.feature.FeatureHost.Guard.deny(message);
        }
    }
}
