package dash.chatmod;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * One word-filter rule. {@code pattern} is a word, a fragment or (kind REGEX, main admin only) an expression.
 * Platform free.
 *
 * @param muteMinutes only for action MUTE
 * @param tellStaff   tell staff on every hit (any action)
 */
public record Rule(String id, Kind kind, String pattern, Action action, int muteMinutes, boolean tellStaff, boolean enabled) {

    /** WORD = whole word (also stretched, leet and spaced out), CONTAINS = inside any text, REGEX = expression on the light text. */
    public enum Kind { WORD, CONTAINS, REGEX }

    /** Ordered by strength: the strongest action of all hits wins. LOG only writes the message log (used by presets). */
    public enum Action { LOG, NOTIFY, WARN, REPLACE, BLOCK, MUTE }

    public static final int MAX_PATTERN = 120;
    private static final Pattern ID = Pattern.compile("[a-z0-9]{3,12}");

    public Rule {
        pattern = pattern == null ? "" : pattern.strip();
        muteMinutes = Math.max(0, Math.min(10_080, muteMinutes));
    }

    public Rule withEnabled(boolean value) {
        return new Rule(id, kind, pattern, action, muteMinutes, tellStaff, value);
    }

    /** Null when the rule is acceptable, else a short reason. */
    public static String problem(Kind kind, String pattern, Action action, int muteMinutes) {
        String p = pattern == null ? "" : pattern.strip();
        if (p.isEmpty()) {
            return "The word or expression is empty.";
        }
        if (p.length() > MAX_PATTERN) {
            return "The word or expression is longer than " + MAX_PATTERN + " characters.";
        }
        for (int i = 0; i < p.length(); i++) {
            if (Character.isISOControl(p.charAt(i))) {
                return "Control characters are not allowed.";
            }
        }
        if (kind == Kind.REGEX) {
            return RegexGuard.problem(p);
        }
        String canon = Normalizer.canonWord(p);
        if (canon.length() < 2) {
            return "The word needs at least two letters or digits.";
        }
        if (kind == Kind.CONTAINS && canon.length() < 3) {
            return "A fragment needs at least three letters (shorter ones hit far too many words).";
        }
        if (action == Action.MUTE && (muteMinutes < 1 || muteMinutes > 10_080)) {
            return "The mute length must be 1 to 10080 minutes.";
        }
        return null;
    }

    public static boolean validId(String id) {
        return id != null && ID.matcher(id).matches();
    }

    // ------------------------------------------------------------------ storage line

    public String toLine() {
        return String.join("|", id, kind.name().toLowerCase(Locale.ROOT), action.name().toLowerCase(Locale.ROOT),
                String.valueOf(muteMinutes), tellStaff ? "1" : "0", enabled ? "1" : "0",
                Base64.getEncoder().withoutPadding().encodeToString(pattern.getBytes(StandardCharsets.UTF_8)));
    }

    /** Parses one stored line; null for anything damaged. */
    public static Rule fromLine(String line) {
        if (line == null) {
            return null;
        }
        String[] p = line.split("\\|", -1);
        if (p.length != 7 || !validId(p[0])) {
            return null;
        }
        try {
            Kind kind = Kind.valueOf(p[1].toUpperCase(Locale.ROOT));
            Action action = Action.valueOf(p[2].toUpperCase(Locale.ROOT));
            String pattern = new String(Base64.getDecoder().decode(p[6]), StandardCharsets.UTF_8);
            if (pattern.isBlank() || pattern.length() > MAX_PATTERN) {
                return null;
            }
            return new Rule(p[0], kind, pattern, action, Integer.parseInt(p[3]), "1".equals(p[4]), "1".equals(p[5]));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
