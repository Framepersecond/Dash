package dash.chatmod;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * The decision logic of chat moderation, free of any server API. {@link #check} is called from the (asynchronous) chat thread:
 * it reads immutable snapshots ({@link ChatConfig}, {@link RuleSet}), keeps a small bounded state per player, and hands
 * everything that needs I/O (log, mute persistence, staff notices) to the {@link Sink}, which must not block. The cost of one
 * message is linear in its (capped) length plus the number of fragment and expression rules, which are capped.
 *
 * <p>Order: exempt players pass, muted players are blocked, then word rules, links, spam. The strongest action wins
 * (MUTE &gt; BLOCK &gt; REPLACE &gt; WARN &gt; NOTIFY). Every blocked message is a strike; enough strikes in the strike window mute
 * the player on the ladder. Platform free.</p>
 */
public final class ChatEngine {
    public enum Category { WORD, LINK, INVITE, IP, REPEAT, FLOOD, CAPS, SIMILAR, MUTE, MUTED, JOIN }

    /** A chat message (or the text of a command) to judge. */
    public record Msg(UUID uuid, String name, String text, String ip, boolean exempt, boolean command) {
        public Msg {
            name = name == null ? "" : name;
            text = text == null ? "" : text;
            ip = ip == null ? "" : ip;
        }
    }

    /** One reason a message was flagged. {@code rule} is the rule id, or the name of the built-in check. */
    public record Hit(Category category, String rule, Rule.Action action, boolean tellStaff, String detail) {
    }

    public record Mute(UUID uuid, String name, long since, long until, String reason, String by, boolean automatic, int minutes) {
        public boolean activeAt(long now) {
            return until > now;
        }
    }

    /**
     * @param allowed   false = do not send the message
     * @param text      what to send when allowed (censored or lower-cased when a rule changed it)
     * @param tell      a line for the player (why it was blocked, warning), or empty
     * @param newMute   a mute that this message caused, or null
     * @param notified  true when staff were told
     */
    public record Verdict(boolean allowed, String text, List<Hit> hits, String tell, Mute newMute, boolean notified) {
        public boolean changed(String original) {
            return allowed && !text.equals(original);
        }
    }

    /** Everything with I/O. Implementations queue the work: these calls are made from the chat thread. */
    public interface Sink {
        void hit(long time, Msg msg, Hit hit, String text);

        void mute(Mute mute);

        void unmute(UUID uuid, String by, long time);

        void notifyStaff(String title, String message);
    }

    private static final class State {
        final ArrayDeque<Long> times = new ArrayDeque<>();
        final ArrayDeque<Recent> recent = new ArrayDeque<>();
        final ArrayDeque<Long> strikes = new ArrayDeque<>();
        final ArrayDeque<Long> joins = new ArrayDeque<>();
        long lastSeen;
        long lastMutedLog;
        long lastNotify;
        long lastJoinFlag;
        String tail = "";
        long tailTime;
    }

    private record Recent(long time, String key, String bigramSource) {
    }

    private final Supplier<ChatConfig> config;
    private final Supplier<RuleSet> rules;
    private final LongSupplier clock;
    private final Sink sink;
    private volatile Supplier<PackSet> packs = () -> null;
    private volatile Supplier<java.util.Collection<String>> names = List::of;
    private static final RuleSet NO_RULES = new RuleSet(List.of());
    private static final long SPLIT_WINDOW_MILLIS = 10_000L;
    private final Map<UUID, State> states = new ConcurrentHashMap<>();
    private final Map<UUID, Mute> mutes = new ConcurrentHashMap<>();
    private final Map<UUID, List<Long>> muteHistory = new ConcurrentHashMap<>();
    private final ArrayDeque<Long> globalNotices = new ArrayDeque<>();
    private static final int MAX_STATES = 20_000;

    public ChatEngine(Supplier<ChatConfig> config, Supplier<RuleSet> rules, LongSupplier clock, Sink sink) {
        this.config = config;
        this.rules = rules;
        this.clock = clock;
        this.sink = sink;
    }

    /** The ready-made word packs (see {@link PackSet}); without them only the owner's own rules apply. */
    public void setPacks(Supplier<PackSet> packs) {
        this.packs = packs == null ? () -> null : packs;
    }

    /** Names of the players who are online: a pack word that is part of a name is never a hit (a player called "Assman"). */
    public void setNames(Supplier<java.util.Collection<String>> names) {
        this.names = names == null ? List::of : names;
    }

    private boolean isName(String senderName, String canon) {
        if (canon.isEmpty()) {
            return false;
        }
        if (Normalizer.canonWord(senderName).equals(canon) || ("a" + Normalizer.canonWord(senderName)).equals(canon)) {
            return true;
        }
        java.util.Collection<String> online = names.get();
        if (online == null) {
            return false;
        }
        int n = 0;
        for (String name : online) {
            String c = Normalizer.canonWord(name);
            if (c.equals(canon) || ("a" + c).equals(canon)) {
                return true;
            }
            if (++n > 300) {
                break;
            }
        }
        return false;
    }

    /** The pack hits of a message: words, and (strict) a word that continues the end of the last message of the same player. */
    private List<PackSet.Found> packHits(PackSet set, Normalizer.Result normalized, String sender, State state, long now) {
        List<PackSet.Found> found = new ArrayList<>(set.match(normalized));
        if (state != null) {
            synchronized (state) {
                PackSet.Found split = now - state.tailTime <= SPLIT_WINDOW_MILLIS ? set.split(state.tail, normalized) : null;
                if (split != null) {
                    found.add(split);
                }
                state.tail = set.tail(normalized);
                state.tailTime = now;
            }
        }
        found.removeIf(f -> isName(sender, f.tokenCanon()));
        return found;
    }

    // ------------------------------------------------------------------ mutes (staff API and persistence)

    /** Loads the mutes and the earlier automatic mutes (for the ladder) read from the store at start. */
    public void load(List<Mute> activeMutes, Map<UUID, List<Long>> automaticMuteTimes) {
        mutes.clear();
        long now = clock.getAsLong();
        for (Mute mute : activeMutes) {
            if (mute.activeAt(now)) {
                mutes.put(mute.uuid(), mute);
            }
        }
        muteHistory.clear();
        automaticMuteTimes.forEach((uuid, times) -> muteHistory.put(uuid, new ArrayList<>(times)));
    }

    public Mute activeMute(UUID uuid) {
        Mute mute = mutes.get(uuid);
        return mute != null && mute.activeAt(clock.getAsLong()) ? mute : null;
    }

    public List<Mute> activeMutes() {
        long now = clock.getAsLong();
        List<Mute> out = new ArrayList<>();
        for (Mute mute : mutes.values()) {
            if (mute.activeAt(now)) {
                out.add(mute);
            }
        }
        out.sort((a, b) -> Long.compare(b.since(), a.since()));
        return out;
    }

    /** A staff member mutes a player (replaces an active mute). */
    public Mute mute(UUID uuid, String name, int minutes, String reason, String by) {
        long now = clock.getAsLong();
        int clamped = Math.max(1, Math.min(10_080, minutes));
        Mute mute = new Mute(uuid, name, now, now + clamped * 60_000L, clean(reason, 160), clean(by, 40), false, clamped);
        mutes.put(uuid, mute);
        sink.mute(mute);
        return mute;
    }

    /** Ends a mute at once. Returns false when the player was not muted. */
    public boolean unmute(UUID uuid, String by) {
        Mute removed = mutes.remove(uuid);
        if (removed == null || !removed.activeAt(clock.getAsLong())) {
            return false;
        }
        sink.unmute(uuid, clean(by, 40), clock.getAsLong());
        return true;
    }

    // ------------------------------------------------------------------ joins

    /** Counts a join; returns true (and logs a JOIN hit) when the player joined suspiciously often in the window. */
    public boolean recordJoin(UUID uuid, String name, String ip) {
        ChatConfig cfg = config.get();
        long now = clock.getAsLong();
        State state = state(uuid, now);
        synchronized (state) {
            long window = cfg.integer("rapid-join.seconds") * 1000L;
            state.joins.addLast(now);
            while (!state.joins.isEmpty() && now - state.joins.peekFirst() > window) {
                state.joins.pollFirst();
            }
            if (state.joins.size() >= cfg.integer("rapid-join.count") && now - state.lastJoinFlag > window) {
                state.lastJoinFlag = now;
                if (cfg.enabled()) {
                    sink.hit(now, new Msg(uuid, name, "", ip, false, false),
                            new Hit(Category.JOIN, "rapid-join", Rule.Action.NOTIFY, false, state.joins.size() + " joins in " + cfg.integer("rapid-join.seconds") + " s"), "");
                }
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ the check

    public Verdict check(Msg msg) {
        ChatConfig cfg = config.get();
        if (!cfg.enabled() || msg.exempt() || msg.text().isBlank()) {
            return allow(msg.text());
        }
        long now = clock.getAsLong();
        Mute active = mutes.get(msg.uuid());
        State state = state(msg.uuid(), now);
        if (active != null) {
            if (active.activeAt(now)) {
                synchronized (state) {
                    if (now - state.lastMutedLog > 60_000L) {
                        state.lastMutedLog = now;
                        sink.hit(now, msg, new Hit(Category.MUTED, "mute", Rule.Action.BLOCK, false, "tried to talk while muted"), msg.text());
                    }
                }
                long left = Math.max(1, (active.until() - now + 59_999L) / 60_000L);
                return new Verdict(false, msg.text(), List.of(new Hit(Category.MUTED, "mute", Rule.Action.BLOCK, false, "muted")),
                        "You are muted for " + left + " more minute" + (left == 1 ? "" : "s") + ".", null, false);
            }
            mutes.remove(msg.uuid(), active);
        }
        Normalizer.Result normalized = Normalizer.normalize(msg.text());
        RuleSet ruleSet = rules.get();
        List<RuleSet.Hit> wordHits = new ArrayList<>(cfg.bool("words.enabled") && ruleSet != null ? ruleSet.match(normalized) : List.of());
        List<Hit> hits = new ArrayList<>(2);
        java.util.Set<String> seenRules = new java.util.HashSet<>();
        PackSet packSet = cfg.bool("words.enabled") ? packs.get() : null;
        List<PackSet.Found> packFound = List.of();
        if (packSet != null && !packSet.isEmpty()) {
            packFound = packHits(packSet, normalized, msg.name(), state, now);
            for (PackSet.Found f : packFound) {
                wordHits.add(new RuleSet.Hit(f.rule(), f.start(), f.end()));
            }
        }
        for (PackSet.Found f : packFound) {
            if (seenRules.add(f.rule().id())) {
                hits.add(new Hit(Category.WORD, f.rule().id(), f.rule().action(), f.rule().tellStaff(), f.explain()));
            }
        }
        for (RuleSet.Hit hit : wordHits) {
            if (seenRules.add(hit.rule().id())) {
                hits.add(new Hit(Category.WORD, hit.rule().id(), hit.rule().action(), hit.rule().tellStaff(),
                        hit.rule().kind().name().toLowerCase(Locale.ROOT) + " rule"));
            }
        }
        for (LinkGuard.Finding finding : cfg.linkGuard().scan(normalized.light())) {
            Category category = switch (finding.kind()) {
                case INVITE -> Category.INVITE;
                case IP -> Category.IP;
                default -> Category.LINK;
            };
            hits.add(new Hit(category, category.name().toLowerCase(Locale.ROOT), Rule.Action.BLOCK, false, finding.text()));
        }
        Verdict verdict;
        synchronized (state) {
            state.lastSeen = now;
            spam(cfg, state, now, msg, normalized, hits);
            if (hits.isEmpty()) {
                return allow(msg.text());
            }
            verdict = decide(cfg, state, now, msg, normalized, ruleSet == null ? NO_RULES : ruleSet, wordHits, hits);
        }
        return verdict;
    }

    /**
     * A dry run for the "test a message" form: the word rules and the link protection on one text, with no player state, no
     * spam checks and no side effects.
     */
    public List<Hit> inspect(String text) {
        ChatConfig cfg = config.get();
        Normalizer.Result normalized = Normalizer.normalize(text);
        RuleSet ruleSet = rules.get();
        List<Hit> hits = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        if (ruleSet != null) {
            for (RuleSet.Hit hit : ruleSet.match(normalized)) {
                if (seen.add(hit.rule().id())) {
                    hits.add(new Hit(Category.WORD, hit.rule().id(), hit.rule().action(), hit.rule().tellStaff(), hit.rule().kind().name().toLowerCase(Locale.ROOT) + " rule"));
                }
            }
        }
        PackSet packSet = cfg.bool("words.enabled") ? packs.get() : null;
        if (packSet != null && !packSet.isEmpty()) {
            for (PackSet.Found f : packSet.match(normalized)) {
                if (!isName("", f.tokenCanon()) && seen.add(f.rule().id())) {
                    hits.add(new Hit(Category.WORD, f.rule().id(), f.rule().action(), f.rule().tellStaff(), f.explain()));
                }
            }
        }
        for (LinkGuard.Finding finding : cfg.linkGuard().scan(normalized.light())) {
            Category category = finding.kind() == LinkGuard.Kind.INVITE ? Category.INVITE : finding.kind() == LinkGuard.Kind.IP ? Category.IP : Category.LINK;
            hits.add(new Hit(category, category.name().toLowerCase(Locale.ROOT), Rule.Action.BLOCK, false, finding.text()));
        }
        return hits;
    }

    private Verdict decide(ChatConfig cfg, State state, long now, Msg msg, Normalizer.Result normalized, RuleSet ruleSet,
            List<RuleSet.Hit> wordHits, List<Hit> hits) {
        boolean block = false;
        boolean warn = false;
        boolean notify = false;
        boolean lower = false;
        int ruleMuteMinutes = 0;
        boolean censor = false;
        for (Hit hit : hits) {
            notify |= hit.tellStaff();
            switch (hit.category()) {
                case WORD -> {
                    switch (hit.action()) {
                        case MUTE -> {
                            block = true;
                            ruleMuteMinutes = Math.max(ruleMuteMinutes, ruleMinutes(wordHits, hit.rule()));
                        }
                        case BLOCK -> block = true;
                        case LOG -> { }
                        case REPLACE -> censor = true;
                        case WARN -> warn = true;
                        case NOTIFY -> notify = true;
                    }
                }
                case CAPS -> {
                    if (hit.action() == Rule.Action.BLOCK) {
                        block = true;
                    } else {
                        lower = true;
                    }
                }
                case MUTE, MUTED, JOIN -> { }
                default -> block = true;
            }
        }
        String text = msg.text();
        if (censor && !block) {
            String censored = ruleSet == null ? null : ruleSet.censor(normalized, wordHits);
            if (censored == null) {
                block = true;
            } else {
                text = censored;
            }
        }
        if (lower && !block) {
            text = text.toLowerCase(Locale.ROOT);
        }
        Mute newMute = null;
        if (block) {
            long window = cfg.strikeWindowMillis();
            state.strikes.addLast(now);
            while (!state.strikes.isEmpty() && now - state.strikes.peekFirst() > window) {
                state.strikes.pollFirst();
            }
            int minutes = 0;
            String why = "";
            if (ruleMuteMinutes > 0) {
                minutes = ruleMuteMinutes;
                why = "chat filter rule";
            } else if (state.strikes.size() >= cfg.integer("strikes.for-mute")) {
                int earlier = earlierAutomaticMutes(msg.uuid(), now, cfg.ladderMemoryMillis());
                minutes = MuteLadder.minutesFor(cfg.ladder(), earlier);
                why = state.strikes.size() + " blocked messages in " + cfg.integer("strikes.window-minutes") + " minutes";
            }
            if (minutes > 0) {
                state.strikes.clear();
                newMute = new Mute(msg.uuid(), msg.name(), now, now + minutes * 60_000L, why, "chat moderation", true, minutes);
                mutes.put(msg.uuid(), newMute);
                muteHistory.computeIfAbsent(msg.uuid(), k -> new ArrayList<>()).add(now);
                sink.mute(newMute);
                notify = true;
            }
        }
        String logText = msg.text().length() > 300 ? msg.text().substring(0, 300) : msg.text();
        java.util.Set<String> loggedPacks = new java.util.HashSet<>();
        for (Hit hit : hits) {
            // the same word can be in the packs of several languages (p-de-watch-1, p-en-watch-1): one line in the log is enough
            boolean pack = hit.category() == Category.WORD && hit.rule() != null && hit.rule().matches("p-[a-z]{2}-.+");
            if (!pack || loggedPacks.add(hit.rule().substring(5) + hit.action())) {
                sink.hit(now, msg, hit, logText);
            }
        }
        if (newMute != null) {
            sink.hit(now, msg, new Hit(Category.MUTE, "ladder", Rule.Action.MUTE, true, newMute.minutes() + " minutes (" + newMute.reason() + ")"), logText);
        }
        boolean notified = false;
        if (notify && cfg.bool("notify") && mayNotify(state, now)) {
            sink.notifyStaff("Chat moderation: " + msg.name(), summary(msg, hits, newMute));
            notified = true;
        }
        String tell = "";
        if (block) {
            tell = cfg.get("block-message") + (newMute == null ? "" : " You are muted for " + newMute.minutes() + " minute" + (newMute.minutes() == 1 ? "" : "s") + ".");
        } else if (warn) {
            tell = cfg.get("warn-message");
        }
        return new Verdict(!block, block ? msg.text() : text, List.copyOf(hits), tell, newMute, notified);
    }

    private static int ruleMinutes(List<RuleSet.Hit> wordHits, String ruleId) {
        int minutes = 0;
        for (RuleSet.Hit hit : wordHits) {
            if (hit.rule().id().equals(ruleId) && hit.rule().action() == Rule.Action.MUTE) {
                minutes = Math.max(minutes, hit.rule().muteMinutes());
            }
        }
        return minutes;
    }

    private int earlierAutomaticMutes(UUID uuid, long now, long memory) {
        List<Long> times = muteHistory.get(uuid);
        if (times == null) {
            return 0;
        }
        times.removeIf(t -> now - t > memory);
        return times.size();
    }

    private boolean mayNotify(State state, long now) {
        if (now - state.lastNotify < 60_000L) {
            return false;
        }
        synchronized (globalNotices) {
            while (!globalNotices.isEmpty() && now - globalNotices.peekFirst() > 60_000L) {
                globalNotices.pollFirst();
            }
            if (globalNotices.size() >= 20) {
                return false;
            }
            globalNotices.addLast(now);
        }
        state.lastNotify = now;
        return true;
    }

    private static String summary(Msg msg, List<Hit> hits, Mute mute) {
        StringBuilder out = new StringBuilder();
        for (Hit hit : hits) {
            if (out.length() > 0) {
                out.append(", ");
            }
            out.append(hit.category().name().toLowerCase(Locale.ROOT));
            if (hit.category() == Category.WORD) {
                out.append(' ').append(hit.rule());
            }
        }
        if (mute != null) {
            out.append("; muted ").append(mute.minutes()).append(" min");
        }
        return out.toString();
    }

    // ------------------------------------------------------------------ spam

    private void spam(ChatConfig cfg, State state, long now, Msg msg, Normalizer.Result n, List<Hit> hits) {
        long floodWindow = cfg.integer("spam.flood-seconds") * 1000L;
        state.times.addLast(now);
        while (state.times.size() > 60 || (!state.times.isEmpty() && now - state.times.peekFirst() > Math.max(floodWindow, 1000L))) {
            state.times.pollFirst();
        }
        if (cfg.bool("spam.flood") && state.times.size() > cfg.integer("spam.flood-messages")) {
            hits.add(new Hit(Category.FLOOD, "flood", Rule.Action.BLOCK, false, state.times.size() + " messages in " + cfg.integer("spam.flood-seconds") + " s"));
        }
        String key = n.squeezed();
        if (key.length() >= 2) {
            boolean repeated = false;
            if (cfg.bool("spam.repeat")) {
                long window = cfg.integer("spam.repeat-seconds") * 1000L;
                int same = 1;
                for (Recent r : state.recent) {
                    if (now - r.time() <= window && r.key().equals(key)) {
                        same++;
                    }
                }
                if (same >= cfg.integer("spam.repeat-count")) {
                    repeated = true;
                    hits.add(new Hit(Category.REPEAT, "repeat", Rule.Action.BLOCK, false, same + " identical messages"));
                }
            }
            if (!repeated && cfg.bool("spam.similar") && key.length() >= 8) {
                long window = cfg.integer("spam.similar-seconds") * 1000L;
                double threshold = cfg.integer("spam.similar-percent") / 100.0;
                for (Recent r : state.recent) {
                    if (now - r.time() <= window && r.key().length() >= 8 && !r.key().equals(key) && dice(r.key(), key) >= threshold) {
                        hits.add(new Hit(Category.SIMILAR, "similar", Rule.Action.BLOCK, false, "almost the same as an earlier message"));
                        break;
                    }
                }
            }
            state.recent.addLast(new Recent(now, key, null));
            while (state.recent.size() > 6) {
                state.recent.pollFirst();
            }
        }
        if (cfg.bool("spam.caps")) {
            int letters = 0;
            int upper = 0;
            String clean = n.clean();
            for (int i = 0; i < clean.length(); i++) {
                char c = clean.charAt(i);
                if (Character.isLetter(c)) {
                    letters++;
                    if (Character.isUpperCase(c)) {
                        upper++;
                    }
                }
            }
            if (letters >= cfg.integer("spam.caps-min-letters") && upper * 100 >= letters * cfg.integer("spam.caps-percent")) {
                hits.add(new Hit(Category.CAPS, "caps", "block".equals(cfg.get("spam.caps-action")) ? Rule.Action.BLOCK : Rule.Action.REPLACE,
                        false, upper + " of " + letters + " letters are capitals"));
            }
        }
    }

    /** Sorensen-Dice coefficient of the letter pairs of two strings (0..1). */
    static double dice(String a, String b) {
        if (a.length() < 2 || b.length() < 2) {
            return a.equals(b) ? 1 : 0;
        }
        Map<Integer, Integer> pairs = new HashMap<>();
        for (int i = 0; i < a.length() - 1; i++) {
            pairs.merge(a.charAt(i) * 65_536 + a.charAt(i + 1), 1, Integer::sum);
        }
        int common = 0;
        for (int i = 0; i < b.length() - 1; i++) {
            int key = b.charAt(i) * 65_536 + b.charAt(i + 1);
            Integer count = pairs.get(key);
            if (count != null && count > 0) {
                pairs.put(key, count - 1);
                common++;
            }
        }
        return 2.0 * common / (a.length() + b.length() - 2);
    }

    // ------------------------------------------------------------------ housekeeping

    /** Drops state of players who were silent for an hour and expired mutes. Call every few minutes. */
    public void cleanup() {
        long now = clock.getAsLong();
        states.entrySet().removeIf(e -> now - e.getValue().lastSeen > 3_600_000L);
        mutes.entrySet().removeIf(e -> !e.getValue().activeAt(now));
        if (states.size() > MAX_STATES) {
            states.clear();
        }
        long memory = config.get().ladderMemoryMillis();
        muteHistory.entrySet().removeIf(e -> {
            e.getValue().removeIf(t -> now - t > memory);
            return e.getValue().isEmpty();
        });
    }

    /** Drops everything held in memory about a player (after an erasure). */
    public void forget(UUID uuid) {
        states.remove(uuid);
        mutes.remove(uuid);
        muteHistory.remove(uuid);
    }

    public int trackedPlayers() {
        return states.size();
    }

    private State state(UUID uuid, long now) {
        State state = states.get(uuid);
        if (state == null) {
            if (states.size() > MAX_STATES) {
                states.clear();
            }
            state = states.computeIfAbsent(uuid, k -> new State());
        }
        return state;
    }

    private static Verdict allow(String text) {
        return new Verdict(true, text, List.of(), "", null, false);
    }

    private static String clean(String text, int max) {
        String t = text == null ? "" : text.strip();
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < t.length() && out.length() < max; i++) {
            char c = t.charAt(i);
            out.append(Character.isISOControl(c) ? ' ' : c);
        }
        return out.toString();
    }
}
