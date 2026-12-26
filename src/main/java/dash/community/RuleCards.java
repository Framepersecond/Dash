package dash.community;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The rules text an admin writes in the panel, turned into cards for the whitelist application. The text stays plain: a line
 * that ends with a colon is a heading and starts a new card; a line that starts with {@code -} (also {@code *} or a bullet
 * sign) is a bullet of the current card; every other line is a sentence of the current card. Text without any heading is one
 * card. Text before the first heading becomes a card of its own ("General"). Blank lines are ignored, nothing is ever
 * interpreted as markup, every value is plain text for the caller to escape. Platform free.
 */
public final class RuleCards {
    /** Cards beyond this are dropped; the rules text is capped at 1200 characters anyway. */
    public static final int MAX_CARDS = 12;

    /** One card: its heading, bullets and plain sentences in the order they appear (bullets and sentences are kept apart). */
    public record Card(String title, List<String> bullets, List<String> notes) {
        /** Number of things to read: bullets plus sentences. */
        public int count() {
            return bullets.size() + notes.size();
        }

        /** True for a heading without anything under it. */
        public boolean empty() {
            return count() == 0;
        }
    }

    private RuleCards() {
    }

    /** The title of the card made of plain text (no heading at all). */
    public static final String ONLY_TITLE = "The rules";
    /** The title of the card for text above the first heading when headings follow. */
    public static final String LEADING_TITLE = "General";

    public static List<Card> parse(String text) {
        List<String[]> items = new ArrayList<>();   // {kind, text} with kind h = heading, b = bullet, n = note
        if (text != null) {
            for (String raw : text.split("\n")) {
                String line = raw.replace('\t', ' ').trim();
                if (line.isEmpty()) {
                    continue;
                }
                if (isBullet(line)) {
                    String body = line.substring(1).trim();
                    if (!body.isEmpty()) {
                        items.add(new String[] {"b", body});
                    }
                } else if (line.endsWith(":") && line.length() > 1) {
                    String title = line.substring(0, line.length() - 1).trim();
                    if (!title.isEmpty()) {
                        items.add(new String[] {"h", title});
                    }
                } else {
                    items.add(new String[] {"n", line});
                }
            }
        }
        boolean anyHeading = items.stream().anyMatch(i -> "h".equals(i[0]));
        List<String> titles = new ArrayList<>();
        List<List<String>> bullets = new ArrayList<>();
        List<List<String>> notes = new ArrayList<>();
        for (String[] item : items) {
            if ("h".equals(item[0])) {
                titles.add(item[1]);
                bullets.add(new ArrayList<>());
                notes.add(new ArrayList<>());
                continue;
            }
            if (titles.isEmpty()) {
                titles.add(anyHeading ? LEADING_TITLE : ONLY_TITLE);
                bullets.add(new ArrayList<>());
                notes.add(new ArrayList<>());
            }
            int last = titles.size() - 1;
            ("b".equals(item[0]) ? bullets : notes).get(last).add(item[1]);
        }
        List<Card> cards = new ArrayList<>();
        for (int i = 0; i < titles.size() && cards.size() < MAX_CARDS; i++) {
            cards.add(new Card(titles.get(i), List.copyOf(bullets.get(i)), List.copyOf(notes.get(i))));
        }
        return List.copyOf(cards);
    }

    private static boolean isBullet(String line) {
        char c = line.charAt(0);
        return c == '-' || c == '\u2022' || c == '\u2013' || (c == '*' && line.length() > 1 && line.charAt(1) == ' ');
    }

    /** A Material icon that fits the card's heading, by plain keywords (English and German); a gavel when nothing fits. */
    public static String icon(String title) {
        String t = title.toLowerCase(Locale.ROOT);
        if (has(t, "grief", "build", "bau", "steal", "stehl", "raid", "protect", "claim")) {
            return "construction";
        }
        if (has(t, "chat", "respect", "respekt", "toxic", "language", "sprache", "insult", "beleid", "behavio", "verhalt", "kind", "nice")) {
            return "forum";
        }
        if (has(t, "cheat", "hack", "mod", "exploit", "bug", "unfair", "client")) {
            return "bolt";
        }
        if (has(t, "pvp", "fight", "kampf", "kill", "combat")) {
            return "swords";
        }
        if (has(t, "spam", "advert", "werbung", "link")) {
            return "block";
        }
        if (has(t, "general", "allgemein", "the rules", "regeln")) {
            return "menu_book";
        }
        if (has(t, "account", "name", "skin", "identity")) {
            return "badge";
        }
        if (has(t, "redstone", "farm", "lag", "perform")) {
            return "memory";
        }
        return "gavel";
    }

    private static boolean has(String text, String... keys) {
        for (String key : keys) {
            if (text.contains(key)) {
                return true;
            }
        }
        return false;
    }
}
