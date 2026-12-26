package dash.chatmod;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * The settings of chat moderation as one immutable snapshot (the chat thread reads a volatile reference to it) plus the table of
 * definitions the settings page is generated from. Every value is clamped; nothing can be set outside its range. Keys live below
 * {@code features.chat-moderation.} in {@code config.yml}. Platform free.
 */
public final class ChatConfig {
    public static final String PREFIX = "features.chat-moderation.";

    public enum Type { BOOL, INT, TEXT, CHOICE }

    public enum IpMode { MASK, HASH, NONE }

    public record Def(String key, Type type, String def, long min, long max, String group, String label, String help, List<String> choices) {
        public Def(String key, Type type, String def, long min, long max, String group, String label, String help) {
            this(key, type, def, min, max, group, label, help, List.of());
        }
    }

    private static Def bool(String key, boolean def, String group, String label, String help) {
        return new Def(key, Type.BOOL, def ? "true" : "false", 0, 1, group, label, help);
    }

    private static Def num(String key, long def, long min, long max, String group, String label, String help) {
        return new Def(key, Type.INT, String.valueOf(def), min, max, group, label, help);
    }

    private static Def text(String key, String def, int max, String group, String label, String help) {
        return new Def(key, Type.TEXT, def, 0, max, group, label, help);
    }

    /** Everything the page lets staff change (the master switch {@code enabled} is separate: main admin only). */
    public static final List<Def> DEFS = List.of(
            bool("ops-bypass", true, "General", "Operators are exempt", "Operators are never checked. Everybody else with the permission dash.chat.bypass is exempt as well."),
            bool("words.enabled", true, "Word filter", "Use the word filter", "The word and expression rules below."),
            text("block-message", "Your message was not sent.", 160, "Word filter", "Text shown to a player whose message was blocked", ""),
            text("warn-message", "Please watch your language.", 160, "Word filter", "Text shown for a warning", ""),
            bool("link.enabled", false, "Link protection", "Block web addresses", "Messages with a web address that is not on the allow-list are blocked."),
            bool("link.invites", true, "Link protection", "Block invite links", "discord.gg, t.me, wa.me, bit.ly and similar."),
            bool("link.ips", true, "Link protection", "Block IP addresses", "Plain IPv4 addresses such as 203.0.113.9."),
            text("link.allow", "", 1500, "Link protection", "Allowed domains (one per line)", "A domain also allows its sub-domains, nothing that only looks like it."),
            bool("spam.repeat", true, "Spam", "Block repeated messages", "The same text again and again."),
            num("spam.repeat-count", 3, 2, 10, "Spam", "Repeated message: blocked from the Nth identical message", ""),
            num("spam.repeat-seconds", 30, 5, 600, "Spam", "Repeated message: time window (seconds)", ""),
            bool("spam.flood", true, "Spam", "Block flooding", "Too many messages in a short time."),
            num("spam.flood-messages", 6, 3, 30, "Spam", "Flooding: messages allowed in the window", ""),
            num("spam.flood-seconds", 8, 2, 120, "Spam", "Flooding: time window (seconds)", ""),
            bool("spam.caps", true, "Spam", "Limit capital letters", "Shouting in capitals."),
            num("spam.caps-min-letters", 10, 5, 100, "Spam", "Capitals: only messages with at least this many letters", ""),
            num("spam.caps-percent", 70, 50, 100, "Spam", "Capitals: share of capital letters that counts as shouting (percent)", ""),
            new Def("spam.caps-action", Type.CHOICE, "lowercase", 0, 0, "Spam", "Capitals: what happens", "", List.of("lowercase", "block")),
            bool("spam.similar", true, "Spam", "Block almost identical messages", "Messages that differ only by a few characters."),
            num("spam.similar-percent", 85, 60, 100, "Spam", "Almost identical: similarity that counts (percent)", ""),
            num("spam.similar-seconds", 60, 5, 600, "Spam", "Almost identical: time window (seconds)", ""),
            num("strikes.window-minutes", 30, 1, 1440, "Strikes and mutes", "A strike counts for (minutes)", "Every blocked message is one strike."),
            num("strikes.for-mute", 3, 1, 20, "Strikes and mutes", "Strikes that lead to an automatic mute", ""),
            text("ladder", "1,10,60", 60, "Strikes and mutes", "Mute ladder (minutes, comma separated)", "First automatic mute 1 minute, the next 10, then 60 and every further one 60. At most 8 steps, each 1 to 10080."),
            num("ladder.memory-hours", 168, 1, 720, "Strikes and mutes", "Earlier mutes count for the ladder for (hours)", ""),
            num("rapid-join.count", 4, 2, 30, "Suspicious players", "Rapid joins: joins that count as suspicious", ""),
            num("rapid-join.seconds", 120, 10, 3600, "Suspicious players", "Rapid joins: time window (seconds)", ""),
            num("log-days", 14, 1, 365, "Message log", "Keep the message log for (days)", "Offending messages are kept with the player, the rule and the text."),
            num("log-max-rows", 20000, 1000, 200000, "Message log", "Keep at most this many entries", "The oldest are removed first."),
            new Def("ip-mode", Type.CHOICE, "mask", 0, 0, "Message log", "Addresses in the log", "mask = last part hidden (203.0.113.x), hash = only a one-way code, none = not stored.", List.of("mask", "hash", "none")),
            bool("commands.filter", false, "Commands", "Check private message commands too", "The text after /msg, /tell and the commands below is checked like chat."),
            text("commands.list", "msg,tell,w,whisper,t,pm,m,r,reply,me,say,teammsg,tm", 300, "Commands", "Commands that carry chat text", "Without the slash, comma separated."),
            text("preset.languages", "", 60, "Presets", "Preset languages", "Language codes of the ready-made word packs, comma separated. Change them on the Presets page."),
            new Def("preset.age", Type.CHOICE, "off", 0, 0, "Presets", "Preset audience", "off, 6, 12, 16 or 18 (modelled on USK and PEGI, not an official rating).", List.of("off", "6", "12", "16", "18")),
            new Def("preset.strictness", Type.CHOICE, "balanced", 0, 0, "Presets", "Preset strictness", "How fuzzy the matching is.", List.of("relaxed", "balanced", "strict")),
            text("preset.categories-off", "", 80, "Presets", "Preset categories that are switched off", ""),
            text("preset.allow", "", 1500, "Presets", "Words the presets must never hit (one per line)", ""),
            bool("notify", true, "Staff", "Tell staff about hits that ask for it", "Discord and in-game, at most one message per player and minute."));

    private static final Map<String, Def> BY_KEY = new LinkedHashMap<>();

    static {
        for (Def def : DEFS) {
            BY_KEY.put(def.key(), def);
        }
    }

    public static Def def(String key) {
        return BY_KEY.get(key);
    }

    // ------------------------------------------------------------------ the snapshot

    private final boolean enabled;
    private final Map<String, String> values;
    private final LinkGuard linkGuard;
    private final List<Integer> ladder;
    private final Set<String> commands;

    private ChatConfig(boolean enabled, Map<String, String> values) {
        this.enabled = enabled;
        this.values = Map.copyOf(values);
        this.ladder = parseLadder(values.get("ladder"));
        this.linkGuard = new LinkGuard(new LinkGuard.Settings(bool("link.enabled"), bool("link.invites"), bool("link.ips"),
                LinkGuard.parseAllowList(values.get("link.allow"))));
        Set<String> cmds = new LinkedHashSet<>();
        for (String part : values.get("commands.list").split("[\\s,;]+")) {
            String c = part.toLowerCase(Locale.ROOT).replaceFirst("^/", "");
            if (c.matches("[a-z0-9_:-]{1,32}") && cmds.size() < 60) {
                cmds.add(c);
            }
        }
        this.commands = Set.copyOf(cmds);
    }

    /** {@code raw} returns the stored value of a key (without the prefix) or null. Master switch is key "enabled". */
    public static ChatConfig parse(Function<String, String> raw) {
        Map<String, String> clean = new LinkedHashMap<>();
        for (Def def : DEFS) {
            clean.put(def.key(), sanitize(def, raw.apply(def.key())));
        }
        String enabled = raw.apply("enabled");
        return new ChatConfig(enabled != null && enabled.trim().equalsIgnoreCase("true"), clean);
    }

    public static ChatConfig defaults() {
        return parse(key -> null);
    }

    /** The value as it will be stored (clamped, normalised); the default for missing or unusable input. */
    public static String sanitize(Def def, String value) {
        String v = value == null ? null : value.strip();
        switch (def.type()) {
            case BOOL:
                if (v == null || v.isEmpty()) {
                    return def.def();
                }
                return v.equalsIgnoreCase("true") || v.equals("1") || v.equalsIgnoreCase("on") ? "true" : "false";
            case INT:
                if (v == null || v.isEmpty()) {
                    return def.def();
                }
                try {
                    long n = Long.parseLong(v);
                    return String.valueOf(Math.max(def.min(), Math.min(def.max(), n)));
                } catch (NumberFormatException ex) {
                    return def.def();
                }
            case CHOICE:
                if (v != null) {
                    String lower = v.toLowerCase(Locale.ROOT);
                    if (def.choices().contains(lower)) {
                        return lower;
                    }
                }
                return def.def();
            default:
                String t = v == null ? def.def() : v;
                StringBuilder out = new StringBuilder();
                for (int i = 0; i < t.length() && out.length() < def.max(); i++) {
                    char c = t.charAt(i);
                    if (c == '\n' || c == '\t' || !Character.isISOControl(c)) {
                        out.append(c == '\t' ? ' ' : c);
                    }
                }
                return out.toString().strip();
        }
    }

    /** Problem text for an input the page must refuse (rather than clamp), or null. */
    public static String problem(Def def, String value) {
        if (def.key().equals("ladder")) {
            if (value == null || value.isBlank()) {
                return "The mute ladder needs at least one step.";
            }
            List<Integer> parsed = parseLadderStrict(value);
            if (parsed == null) {
                return "The mute ladder must be 1 to 8 numbers between 1 and 10080, separated by commas.";
            }
        }
        if (def.type() == Type.INT && value != null && !value.isBlank()) {
            try {
                long n = Long.parseLong(value.strip());
                if (n < def.min() || n > def.max()) {
                    return def.label() + ": " + def.min() + " to " + def.max() + ".";
                }
            } catch (NumberFormatException ex) {
                return def.label() + " must be a number.";
            }
        }
        return null;
    }

    public static List<Integer> parseLadderStrict(String text) {
        List<Integer> out = new ArrayList<>();
        for (String part : text.split("[,;\\s]+")) {
            if (part.isBlank()) {
                continue;
            }
            try {
                int n = Integer.parseInt(part.strip());
                if (n < 1 || n > 10_080 || out.size() >= 8) {
                    return null;
                }
                out.add(n);
            } catch (NumberFormatException ex) {
                return null;
            }
        }
        return out.isEmpty() ? null : out;
    }

    static List<Integer> parseLadder(String text) {
        List<Integer> parsed = text == null ? null : parseLadderStrict(text);
        return parsed == null ? List.of(1, 10, 60) : List.copyOf(parsed);
    }

    // ------------------------------------------------------------------ typed access

    public boolean enabled() {
        return enabled;
    }

    public String get(String key) {
        String value = values.get(key);
        return value == null ? "" : value;
    }

    public boolean bool(String key) {
        return "true".equals(values.get(key));
    }

    public int integer(String key) {
        try {
            return Integer.parseInt(values.get(key));
        } catch (NumberFormatException ex) {
            Def def = BY_KEY.get(key);
            return def == null ? 0 : Integer.parseInt(def.def());
        }
    }

    public Map<String, String> values() {
        return values;
    }

    public LinkGuard linkGuard() {
        return linkGuard;
    }

    public List<Integer> ladder() {
        return ladder;
    }

    public Set<String> commands() {
        return commands;
    }

    public IpMode ipMode() {
        return switch (values.get("ip-mode")) {
            case "hash" -> IpMode.HASH;
            case "none" -> IpMode.NONE;
            default -> IpMode.MASK;
        };
    }

    public long strikeWindowMillis() {
        return integer("strikes.window-minutes") * 60_000L;
    }

    public long ladderMemoryMillis() {
        return integer("ladder.memory-hours") * 3_600_000L;
    }

    public long logRetentionMillis() {
        return integer("log-days") * 86_400_000L;
    }
}
