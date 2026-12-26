package dash.web;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * How the text of a ticket is stored and read. One ticket is one text: the report of the player, then every answer behind a marker line
 * ("--- Staff reply · name · time ---" or "--- Player reply · name · time ---"). Everything a player writes goes through
 * {@link #neutral} first, so a player can never type a marker line of their own and pass as staff. Platform free.
 */
public final class TicketText {
    private TicketText() {
    }

    /** One message of the conversation: the report itself, an answer of staff or an answer of the player. */
    public record Message(Kind kind, String who, String at, String text) {
        public boolean staff() {
            return kind == Kind.STAFF;
        }
    }

    public enum Kind { REPORT, STAFF, PLAYER }

    private static final Pattern MARK = Pattern.compile("\n\n--- (Staff|Player) reply \u00b7 ([^\n]*?) \u00b7 ([^\n]*?) ---\n");
    private static final Pattern CATEGORY = Pattern.compile("^Category: ([a-z_]+)\n\n");
    private static final Pattern LINE_START_DASHES = Pattern.compile("(?m)^([ \\t]*)-{3,}");

    /** Text written by a person outside the panel: a line that starts with "---" gets an en dash, so it can never look like a marker. */
    public static String neutral(String text) {
        if (text == null) {
            return "";
        }
        return LINE_START_DASHES.matcher(text.replace("\r", "")).replaceAll("$1\u2013--");
    }

    /** A name inside a marker line: no line break, no separator dot. */
    private static String tag(String value, String fallback) {
        String clean = value == null ? "" : value.replaceAll("[\\p{Cntrl}\u00b7]", " ").trim();
        if (clean.length() > 40) {
            clean = clean.substring(0, 40);
        }
        return clean.isEmpty() ? fallback : clean;
    }

    public static String staffMark(String actor, Instant at) {
        return "\n\n--- Staff reply \u00b7 " + tag(actor, "staff") + " \u00b7 " + at + " ---\n";
    }

    public static String playerMark(String name, Instant at) {
        return "\n\n--- Player reply \u00b7 " + tag(name, "player") + " \u00b7 " + at + " ---\n";
    }

    /** The category key of a stored text ("" when the text has none). */
    public static String category(String body) {
        Matcher m = CATEGORY.matcher(body == null ? "" : body);
        return m.find() ? m.group(1) : "";
    }

    /** The text without the category line. */
    public static String withoutCategory(String body) {
        String text = body == null ? "" : body;
        Matcher m = CATEGORY.matcher(text);
        return m.find() ? text.substring(m.end()) : text;
    }

    /** The same text with another category key in front (a text without a category line gets one). */
    public static String withCategory(String body, String key) {
        return "Category: " + key + "\n\n" + withoutCategory(body);
    }

    /** The conversation in the order it happened. The first entry is always the report (it can be empty). */
    public static List<Message> messages(String author, String createdAt, String body) {
        String text = withoutCategory(body);
        List<Message> out = new ArrayList<>();
        Matcher m = MARK.matcher(text);
        int last = 0;
        Kind kind = Kind.REPORT;
        String who = author;
        String at = createdAt;
        while (m.find()) {
            out.add(new Message(kind, who, at, text.substring(last, m.start()).trim()));
            kind = "Staff".equals(m.group(1)) ? Kind.STAFF : Kind.PLAYER;
            who = m.group(2);
            at = m.group(3);
            last = m.end();
        }
        out.add(new Message(kind, who, at, text.substring(last).trim()));
        return out;
    }

    /** True when the stored text has an answer of the player after the report. */
    public static boolean hasPlayerReply(String body) {
        Matcher m = MARK.matcher(body == null ? "" : body);
        while (m.find()) {
            if ("Player".equals(m.group(1))) {
                return true;
            }
        }
        return false;
    }

    /** Number of staff answers; used to know when staff answered since the player was last told. */
    public static int staffReplies(String body) {
        int n = 0;
        Matcher m = MARK.matcher(body == null ? "" : body);
        while (m.find()) {
            if ("Staff".equals(m.group(1))) {
                n++;
            }
        }
        return n;
    }

    /** The first marker of any kind cuts the player's own report from the answers. */
    public static int firstMarker(String body) {
        Matcher m = MARK.matcher(body == null ? "" : body);
        return m.find() ? m.start() : -1;
    }

    public static boolean isClosed(String status) {
        String s = status == null ? "" : status.toLowerCase(Locale.ROOT);
        return s.equals("resolved") || s.equals("dismissed");
    }
}
