package dash.modules;

import dash.ops.OpsUi;
import dash.web.M3;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The guide for authors as a page of Dash. The text is {@code modules/GUIDE.md}, in other languages {@code modules/guide/<language>.md}
 * with the same structure. Knows only the few Markdown forms these files use.
 */
final class ModuleGuide {
    private static final Pattern INLINE = Pattern.compile("`([^`]+)`|\\*\\*([^*]+)\\*\\*");
    private static final Pattern NUMBERED = Pattern.compile("\\d+\\. .*");
    private static final String[] ICONS = {"description", "tune", "terminal", "format_list_numbered", "function", "web", "speed"};

    private ModuleGuide() {
    }

    static String source(String language) {
        String text = language != null && language.matches("[a-z]{2}(-[a-z]{2})?") ? ModuleCatalog.resource("guide/" + language + ".md") : "";
        return text.isEmpty() ? ModuleCatalog.resource("GUIDE.md") : text;
    }

    /** The page without its frame: head, table of contents and one card per chapter. */
    static String html(String language) {
        List<String> titles = new ArrayList<>();
        List<List<String>> chapters = new ArrayList<>();
        String title = "";
        List<String> now = new ArrayList<>();
        List<String> intro = now;
        boolean code = false;
        for (String line : source(language).split("\\R")) {
            code ^= line.startsWith("```");
            if (!code && line.startsWith("# ")) {
                title = line.substring(2);
            } else if (!code && line.startsWith("## ")) {
                titles.add(line.substring(3));
                chapters.add(now = new ArrayList<>());
            } else {
                now.add(line);
            }
        }
        StringBuilder toc = new StringBuilder("<nav class=\"mod-toc\" aria-label=\"Guide\">");
        StringBuilder cards = new StringBuilder();
        for (int i = 0; i < titles.size(); i++) {
            String icon = ICONS[Math.min(i, ICONS.length - 1)];
            toc.append("<a href=\"#guide-").append(i + 1).append("\" data-i18n-skip>").append(inline(titles.get(i))).append("</a>");
            cards.append("<div class=\"mod-chapter\" id=\"guide-").append(i + 1).append("\" data-i18n-skip>")
                    .append(OpsUi.card(icon, titles.get(i), null, "<div class=\"mod-doc\">" + blocks(chapters.get(i)) + "</div>")).append("</div>");
        }
        String buttons = M3.linkButton("filled", "build", "Open the builder", "/modules/build", null) + M3.linkButton("tonal", "download", "Example file", "/api/modules/example", "download data-m3-full");
        return "<a class=\"mod-back\" href=\"/modules\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">arrow_back</span>All modules</a>"
                + OpsUi.hero("primary", 8, "", "menu_book", "Guide", "<span data-i18n-skip>" + inline(title) + "</span>",
                        "This page is for experts. The builder does the same without a file.", "", buttons)
                + "<div class=\"ops-card mod-doc\" data-i18n-skip>" + blocks(intro) + "</div>" + toc.append("</nav>") + cards;
    }

    static String blocks(List<String> lines) {
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < lines.size()) {
            String line = lines.get(i);
            if (line.isBlank()) {
                i++;
            } else if (line.startsWith("```")) {
                StringBuilder code = new StringBuilder();
                for (i++; i < lines.size() && !lines.get(i).startsWith("```"); i++) {
                    code.append(lines.get(i)).append('\n');
                }
                i++;
                out.append("<pre translate=\"no\" tabindex=\"0\"><code>").append(M3.esc(code.toString().stripTrailing())).append("</code></pre>");
            } else if (line.startsWith("|")) {
                List<String> head = cells(line);
                out.append("<table><thead><tr>");
                head.forEach(h -> out.append("<th scope=\"col\">").append(inline(h)).append("</th>"));
                out.append("</tr></thead><tbody>");
                for (i += 2; i < lines.size() && lines.get(i).startsWith("|"); i++) {
                    out.append("<tr>");
                    cells(lines.get(i)).forEach(c -> out.append("<td>").append(inline(c)).append("</td>"));
                    out.append("</tr>");
                }
                out.append("</tbody></table>");
            } else if (line.startsWith("* ") || NUMBERED.matcher(line).matches()) {
                boolean numbers = !line.startsWith("* ");
                out.append(numbers ? "<ol>" : "<ul>");
                while (i < lines.size() && !lines.get(i).isBlank()) {
                    StringBuilder item = new StringBuilder(lines.get(i).substring(lines.get(i).indexOf(' ') + 1));
                    for (i++; i < lines.size() && lines.get(i).startsWith("  "); i++) {
                        item.append(' ').append(lines.get(i).strip());
                    }
                    out.append("<li>").append(inline(item.toString())).append("</li>");
                }
                out.append(numbers ? "</ol>" : "</ul>");
            } else {
                StringBuilder text = new StringBuilder(line);
                for (i++; i < lines.size() && !lines.get(i).isBlank(); i++) {
                    text.append(' ').append(lines.get(i).strip());
                }
                out.append("<p>").append(inline(text.toString())).append("</p>");
            }
        }
        return out.toString();
    }

    private static List<String> cells(String row) {
        return List.of(row.strip().replaceAll("^\\| | \\|$", "").split(" \\| "));
    }

    private static String inline(String text) {
        StringBuilder out = new StringBuilder();
        Matcher m = INLINE.matcher(text);
        int end = 0;
        while (m.find()) {
            out.append(M3.esc(text.substring(end, m.start())));
            out.append(m.group(1) != null ? "<code translate=\"no\">" + M3.esc(m.group(1)) + "</code>" : "<b>" + M3.esc(m.group(2)) + "</b>");
            end = m.end();
        }
        return out.append(M3.esc(text.substring(end))).toString();
    }
}
