package dash.chatmod;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The ready-made chat rules: which categories exist, what an audience age decides (modelled on the age ratings of USK and PEGI,
 * not an official rating) and what the strictness decides. Platform free; the word lists themselves are data files ({@link PackLibrary}).
 */
public final class Presets {
    private Presets() {
    }

    /** The word categories of a pack, in the order the page shows them. */
    public enum Category {
        MILD("mild", "Mild swearing", "Everyday swearing: damn, crap, hell.", "sentiment_neutral"),
        STRONG("strong", "Strong insults", "Hard insults and vulgar words.", "sentiment_extremely_dissatisfied"),
        SEXUAL("sexual", "Sexual content", "Sexual words and propositions.", "no_adult_content"),
        HATE("hate", "Hate and slurs", "Slurs and hate against groups of people.", "report"),
        THREAT("threat", "Threats and self-harm", "Threats, wishes of harm and calls to self-harm.", "warning"),
        DRUGS("drugs", "Drugs", "Drug names and dealing.", "medication"),
        SCAM("scam", "Scams and advertising", "Free-item scams, cheat and account sellers, server ads.", "phishing"),
        SELFHARM("selfharm", "May need help", "Someone writes that they want to hurt themselves. Never muted or blocked: staff are told so they can reach out.", "volunteer_activism"),
        WATCH("watch", "Worth a look", "Normal in chat, but sometimes advertising or a scam. Only logged.", "visibility");

        private final String key;
        private final String label;
        private final String help;
        private final String icon;

        Category(String key, String label, String help, String icon) {
            this.key = key;
            this.label = label;
            this.help = help;
            this.icon = icon;
        }

        public String key() {
            return key;
        }

        public String label() {
            return label;
        }

        public String help() {
            return help;
        }

        public String icon() {
            return icon;
        }

        public static Category of(String key) {
            String k = key == null ? "" : key.strip().toLowerCase(Locale.ROOT);
            for (Category c : values()) {
                if (c.key.equals(k)) {
                    return c;
                }
            }
            return null;
        }
    }

    /** How fuzzy the matching is. */
    public enum Strictness {
        RELAXED("relaxed", "Relaxed", "Only whole words, also when written with digits, symbols, look-alike letters or spaced out. Fewest false alarms."),
        BALANCED("balanced", "Balanced", "Also word endings (stems), doubled or dropped letters. Recommended."),
        STRICT("strict", "Strict", "Also one-letter typos, hidden inside longer words, written backwards and split over two messages. Can hit harmless words.");

        private final String key;
        private final String label;
        private final String help;

        Strictness(String key, String label, String help) {
            this.key = key;
            this.label = label;
            this.help = help;
        }

        public String key() {
            return key;
        }

        public String label() {
            return label;
        }

        public String help() {
            return help;
        }

        public static Strictness of(String key) {
            for (Strictness s : values()) {
                if (s.key.equalsIgnoreCase(key == null ? "" : key.strip())) {
                    return s;
                }
            }
            return BALANCED;
        }
    }

    /** What happens to a message: the action, and for MUTE the minutes. {@code null} stands for "off". */
    public record Reaction(Rule.Action action, int muteMinutes) {
    }

    /** The audience ages. */
    public static final List<Integer> AGES = List.of(6, 12, 16, 18);

    /** One row per category, one reaction per severity 1..3 ("-" off, L log, R replace with ***, B block, M<minutes> mute). */
    private static final Map<Integer, Map<Category, String>> MATRIX = new LinkedHashMap<>();

    static {
        MATRIX.put(6, Map.of(Category.MILD, "R,R,B", Category.STRONG, "B,B,M10", Category.SEXUAL, "B,B,M10", Category.HATE, "M30,M30,M60",
                Category.THREAT, "M30,M30,M60", Category.DRUGS, "B,B,B", Category.SCAM, "B,B,M30", Category.SELFHARM, "N,N,N", Category.WATCH, "L,L,L"));
        MATRIX.put(12, Map.of(Category.MILD, "L,R,R", Category.STRONG, "R,B,B", Category.SEXUAL, "B,B,B", Category.HATE, "M15,M30,M30",
                Category.THREAT, "M15,M30,M30", Category.DRUGS, "B,B,B", Category.SCAM, "B,B,M30", Category.SELFHARM, "N,N,N", Category.WATCH, "L,L,L"));
        MATRIX.put(16, Map.of(Category.MILD, "-,L,R", Category.STRONG, "R,R,B", Category.SEXUAL, "L,R,B", Category.HATE, "M10,M15,M30",
                Category.THREAT, "M10,M15,M30", Category.DRUGS, "-,L,R", Category.SCAM, "B,B,M30", Category.SELFHARM, "N,N,N", Category.WATCH, "L,L,L"));
        MATRIX.put(18, Map.of(Category.MILD, "-,-,L", Category.STRONG, "-,L,R", Category.SEXUAL, "-,-,L", Category.HATE, "B,M10,M15",
                Category.THREAT, "B,M10,M15", Category.DRUGS, "-,-,-", Category.SCAM, "B,B,M30", Category.SELFHARM, "N,N,N", Category.WATCH, "L,L,L"));
    }

    /** The reaction to a word of {@code category} and {@code severity} (1..3) for an audience age; null when nothing happens. */
    public static Reaction reaction(int age, Category category, int severity) {
        Map<Category, String> row = MATRIX.get(age);
        if (row == null || category == null) {
            return null;
        }
        String[] cells = row.get(category).split(",");
        String cell = cells[Math.max(0, Math.min(cells.length - 1, severity - 1))];
        return parse(cell);
    }

    private static Reaction parse(String cell) {
        return switch (cell.charAt(0)) {
            case 'L' -> new Reaction(Rule.Action.LOG, 0);
            case 'N' -> new Reaction(Rule.Action.NOTIFY, 0);
            case 'R' -> new Reaction(Rule.Action.REPLACE, 0);
            case 'B' -> new Reaction(Rule.Action.BLOCK, 0);
            case 'M' -> new Reaction(Rule.Action.MUTE, Integer.parseInt(cell.substring(1)));
            default -> null;
        };
    }

    /** A short description of a reaction for the page. */
    public static String describe(Reaction reaction) {
        if (reaction == null) {
            return "Allowed";
        }
        return switch (reaction.action()) {
            case LOG -> "Only logged";
            case NOTIFY -> "Tells staff";
            case REPLACE -> "Replaced with ***";
            case BLOCK -> "Blocked";
            case MUTE -> "Blocked and muted " + reaction.muteMinutes() + " min";
            default -> reaction.action().name().toLowerCase(Locale.ROOT);
        };
    }

    public static String ageLabel(int age) {
        return switch (age) {
            case 6 -> "Ages 6 and up";
            case 12 -> "Ages 12 and up";
            case 16 -> "Ages 16 and up";
            case 18 -> "Adults only";
            default -> "Off";
        };
    }

    public static String ageHelp(int age) {
        return switch (age) {
            case 6 -> "A server for children. Almost nothing gets through.";
            case 12 -> "Swearing is censored, sexual words are blocked.";
            case 16 -> "Strong insults are censored, mild swearing passes.";
            case 18 -> "Only hate, threats and scams are stopped.";
            default -> "No ready-made rules.";
        };
    }

    // ------------------------------------------------------------------ the settings (stored in the config)

    /** The chosen preset: languages, audience age (0 = off), strictness, switched-off categories and the owner's exceptions. */
    public record Settings(Set<String> languages, int age, Strictness strictness, Set<Category> disabled, Set<String> allow) {
        public boolean active() {
            return age > 0 && !languages.isEmpty();
        }

        public static Settings off() {
            return new Settings(Set.of(), 0, Strictness.BALANCED, Set.of(), Set.of());
        }

        public Settings {
            // sorted, so the pack that is named for a word in several languages does not change with every server start
            languages = java.util.Collections.unmodifiableSet(new java.util.TreeSet<>(languages));
            disabled = java.util.Collections.unmodifiableSet(new java.util.TreeSet<>(disabled));
            allow = java.util.Collections.unmodifiableSet(new java.util.TreeSet<>(allow));
        }
    }

    public static Settings read(ChatConfig cfg) {
        return parse(cfg.get("preset.languages"), cfg.get("preset.age"), cfg.get("preset.strictness"), cfg.get("preset.categories-off"), cfg.get("preset.allow"));
    }

    /** Any text becomes valid settings: unknown languages, ages and categories are ignored. */
    public static Settings parse(String languages, String ageText, String strictness, String categoriesOff, String allowText) {
        java.util.LinkedHashSet<String> langs = new java.util.LinkedHashSet<>();
        for (String part : (languages == null ? "" : languages).split("[\\s,;]+")) {
            String l = part.toLowerCase(Locale.ROOT);
            if (PackLibrary.LANGUAGES.containsKey(l)) {
                langs.add(l);
            }
        }
        int age;
        try {
            age = Integer.parseInt((ageText == null ? "" : ageText).strip());
        } catch (NumberFormatException ignored) {
            age = 0;
        }
        if (!AGES.contains(age)) {
            age = 0;
        }
        java.util.LinkedHashSet<Category> off = new java.util.LinkedHashSet<>();
        for (String part : (categoriesOff == null ? "" : categoriesOff).split("[\\s,;]+")) {
            Category c = Category.of(part);
            if (c != null) {
                off.add(c);
            }
        }
        java.util.LinkedHashSet<String> allow = new java.util.LinkedHashSet<>();
        for (String part : (allowText == null ? "" : allowText).split("[\\r\\n,;]+")) {
            String canon = Normalizer.canonWord(part);
            if (canon.length() >= 2 && allow.size() < 200) {
                allow.add(canon);
            }
        }
        return new Settings(langs, age, Strictness.of(strictness), off, allow);
    }

    /** The values to store for {@code settings} (config key to text). */
    public static Map<String, String> toConfig(Settings s) {
        Map<String, String> out = new LinkedHashMap<>();
        out.put("preset.languages", String.join(",", s.languages()));
        out.put("preset.age", s.age() == 0 ? "off" : String.valueOf(s.age()));
        out.put("preset.strictness", s.strictness().key());
        List<String> off = new ArrayList<>();
        for (Category c : s.disabled()) {
            off.add(c.key());
        }
        out.put("preset.categories-off", String.join(",", off));
        return out;
    }
}
