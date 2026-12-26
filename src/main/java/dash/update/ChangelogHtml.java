package dash.update;

import dash.web.M3;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Shows a changelog that somebody else wrote. The text is escaped first; after that only a handful of fixed tags without
 * attributes is added for headings, lists, bold text and code. Links and pictures are reduced to their label, so nothing in
 * a changelog can load, link or run anything. Platform free.
 */
final class ChangelogHtml {
    private static final Pattern IMAGE = Pattern.compile("!\\[([^\\]\\n]{0,300})\\]\\([^)\\n]{0,1000}\\)");
    private static final Pattern LINK = Pattern.compile("\\[([^\\]\\n]{1,300})\\]\\([^)\\n]{0,1000}\\)");
    private static final Pattern BOLD = Pattern.compile("\\*\\*([^*\\n]{1,500})\\*\\*");
    private static final Pattern CODE = Pattern.compile("`([^`\\n]{1,300})`");
    private static final Pattern BULLET = Pattern.compile("^\\s*(?:[-*+]|\\d{1,3}[.)])\\s+(.*)$");
    private static final Pattern HEADING = Pattern.compile("^\\s*#{1,6}\\s+(.*?)\\s*#*$");
    private static final Pattern RULE = Pattern.compile("^\\s*(?:-{3,}|\\*{3,}|_{3,}|={3,})\\s*$");

    private ChangelogHtml() {
    }

    static String render(String raw) {
        StringBuilder out = new StringBuilder();
        boolean list = false;
        boolean para = false;
        boolean fence = false;
        for (String line : lines(raw)) {
            if (line.trim().startsWith("```")) {
                out.append(list ? "</ul>" : "").append(para ? "</p>" : "").append(fence ? "</pre>" : "<pre>");
                list = false;
                para = false;
                fence = !fence;
                continue;
            }
            if (fence) {
                out.append(M3.esc(line)).append('\n');
                continue;
            }
            java.util.regex.Matcher bullet = BULLET.matcher(line);
            java.util.regex.Matcher heading = HEADING.matcher(line);
            boolean isBullet = bullet.matches();
            boolean isHeading = !isBullet && heading.matches();
            boolean blank = line.isBlank() || (!isBullet && RULE.matcher(line).matches());
            if (list && !isBullet) {
                out.append("</ul>");
                list = false;
            }
            if (para && (isBullet || isHeading || blank)) {
                out.append("</p>");
                para = false;
            }
            if (blank) {
                continue;
            }
            if (isBullet) {
                out.append(list ? "" : "<ul>").append("<li>").append(inline(bullet.group(1))).append("</li>");
                list = true;
            } else if (isHeading) {
                out.append("<h4>").append(inline(heading.group(1))).append("</h4>");
            } else {
                out.append(para ? "<br>" : "<p>").append(inline(line.trim()));
                para = true;
            }
        }
        return out.append(list ? "</ul>" : "").append(para ? "</p>" : "").append(fence ? "</pre>" : "").toString();
    }

    /** The first points of the changelog as one line of plain text (not escaped); empty when there is nothing to read. */
    static String preview(String raw, int max) {
        List<String> parts = new ArrayList<>();
        int length = 0;
        for (String line : lines(raw)) {
            if (line.isBlank() || HEADING.matcher(line).matches() || RULE.matcher(line).matches() || line.trim().startsWith("```")) {
                continue;
            }
            java.util.regex.Matcher bullet = BULLET.matcher(line);
            String text = plain(bullet.matches() ? bullet.group(1) : line).trim();
            if (!text.isEmpty()) {
                parts.add(text);
                length += text.length();
            }
            if (parts.size() >= 4 || length >= max) {
                break;
            }
        }
        String text = String.join(" · ", parts);
        return text.length() <= max ? text : text.substring(0, max).trim() + "…";
    }

    private static String[] lines(String raw) {
        return (raw == null ? "" : raw).replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
    }

    private static String plain(String text) {
        String t = IMAGE.matcher(text).replaceAll("$1");
        t = LINK.matcher(t).replaceAll("$1");
        return CODE.matcher(BOLD.matcher(t).replaceAll("$1")).replaceAll("$1");
    }

    private static String inline(String text) {
        String t = LINK.matcher(IMAGE.matcher(text).replaceAll("$1")).replaceAll("$1");
        t = M3.esc(t);
        return CODE.matcher(BOLD.matcher(t).replaceAll("<b>$1</b>")).replaceAll("<code>$1</code>");
    }
}
