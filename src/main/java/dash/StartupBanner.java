package dash;

import java.util.ArrayList;
import java.util.List;

/** The version number in large digits for the server log at startup, drawn from the real version so it cannot go stale. */
public final class StartupBanner {
    private static final String[][] DIGITS = {
            {" 000 ", "0   0", "0   0", "0   0", " 000 "},
            {"  1  ", " 11  ", "  1  ", "  1  ", "11111"},
            {"2222 ", "    2", " 222 ", "2    ", "22222"},
            {"3333 ", "    3", " 333 ", "    3", "3333 "},
            {"4   4", "4   4", "44444", "    4", "    4"},
            {"55555", "5    ", "5555 ", "    5", "5555 "},
            {" 666 ", "6    ", "6666 ", "6   6", " 666 "},
            {"77777", "    7", "   7 ", "  7  ", "  7  "},
            {" 888 ", "8   8", " 888 ", "8   8", " 888 "},
            {" 999 ", "9   9", " 9999", "    9", " 999 "}};

    private StartupBanner() {
    }

    /** "5.1.0" is drawn as 5.1; a third part is only shown when it is not zero. */
    public static List<String> lines(String version) {
        String shown = shorten(version);
        List<String> out = new ArrayList<>();
        if (shown.isEmpty()) {
            return out;
        }
        List<String> rows = new ArrayList<>();
        int width = 0;
        for (int row = 0; row < 5; row++) {
            StringBuilder line = new StringBuilder("  ");
            for (char c : shown.toCharArray()) {
                line.append(c == '.' ? (row == 4 ? "." : " ") : DIGITS[c - '0'][row]).append("  ");
            }
            rows.add(line.toString());
            width = Math.max(width, line.length());
        }
        out.add("=".repeat(width));
        out.addAll(rows);
        out.add("=".repeat(width));
        return out;
    }

    static String shorten(String version) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^v?(\\d{1,4}\\.\\d{1,4})(\\.\\d{1,4})?").matcher(version == null ? "" : version.trim());
        if (!m.find()) {
            return "";
        }
        return m.group(2) == null || m.group(2).equals(".0") ? m.group(1) : m.group(1) + m.group(2);
    }
}
