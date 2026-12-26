package dash.community;

import dash.web.M3;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Building blocks of the community admin pages (whitelist applications, ban appeals, public tickets, status editor, Tickets inbox,
 * cooldowns): the header band in the tonal role of the page, stat tiles, tabs, faces, empty states, switch rows, cards. The look is
 * {@code web/adm/community.css} (plus one page file each), the behaviour {@code web/adm/community.js}; both are real files in the jar
 * that {@link #assets} puts into the page once. The public pages (PublicKit) and these staff pages share the roles, so the staff side
 * of a page wears the colour of its public counterpart. Every text parameter is plain text and escaped here; parameters named
 * {@code ...Html} must be safe markup built with these methods. Platform free.
 */
public final class AdmKit {
    /** The tonal role of a page: hero colour, selected states and accents follow it (see the {@code data-role} rules in community.css). */
    public enum Role {
        PRIMARY("primary"), SECONDARY("secondary"), TERTIARY("tertiary"), ERROR("error"), OK("ok"), WARN("warn"), INFO("info"), DANGER("danger");

        private final String key;

        Role(String key) {
            this.key = key;
        }

        public String key() {
            return key;
        }
    }

    /** One tab of a page; {@code count} below 0 shows no number, {@code hot} paints the number as "needs attention". */
    public record Tab(String id, String icon, String label, int count, boolean hot) {
        public Tab(String id, String icon, String label) {
            this(id, icon, label, -1, false);
        }
    }

    private static final String SHARED_CSS = "web/adm/community.css";
    private static final String SHARED_JS = "web/adm/community.js";
    private static final Pattern URL = Pattern.compile("https?://[^\\s<>\"']+");

    private AdmKit() {
    }

    // ------------------------------------------------------------------ assets

    /** The stylesheet of the page: the shared file plus {@code web/adm/<extra>.css} for every name in {@code extra}. Read from the jar once. */
    static String css(String... extra) {
        StringBuilder css = new StringBuilder(Cache.get(SHARED_CSS));
        for (String name : extra) {
            css.append('\n').append(Cache.get("web/adm/" + name.replaceAll("[^a-z0-9-]", "") + ".css"));
        }
        return css.toString();
    }

    /**
     * The script of the page: the shared file, {@code web/adm/<extra>.js} for every name in {@code extra} (they register themselves in
     * {@code __cmKit.pages}) and the call that starts every {@code .cm} root found (also after the panel's soft navigation).
     */
    static String js(String... extra) {
        StringBuilder js = new StringBuilder(Cache.get(SHARED_JS));
        for (String name : extra) {
            js.append('\n').append(Cache.get("web/adm/" + name.replaceAll("[^a-z0-9-]", "") + ".js"));
        }
        return js.append("\n;window.__cmKit&&window.__cmKit.boot();").toString();
    }

    /** The English texts the scripts show ({@code web/adm/community-texts.txt}, plus one file per extra name), for the translation list. */
    public static List<String> scriptTexts(String... extra) {
        java.util.ArrayList<String> out = new java.util.ArrayList<>(lines("web/adm/community-texts.txt"));
        for (String name : extra) {
            out.addAll(lines("web/adm/" + name.replaceAll("[^a-z0-9-]", "") + "-texts.txt"));
        }
        return out;
    }

    private static List<String> lines(String resource) {
        return Cache.get(resource).lines().map(String::strip).filter(l -> !l.isEmpty() && !l.startsWith("#")).toList();
    }

    /** Resource text, read once and with LF line endings. */
    static final class Cache {
        private static final java.util.Map<String, String> TEXT = new java.util.concurrent.ConcurrentHashMap<>();

        static String get(String resource) {
            return TEXT.computeIfAbsent(resource, r -> {
                try (InputStream in = AdmKit.class.getClassLoader().getResourceAsStream(r)) {
                    return in == null ? "" : new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
                } catch (IOException ex) {
                    return "";
                }
            });
        }
    }

    // ------------------------------------------------------------------ page frame

    /**
     * A whole page: the stylesheet, the root and the script that boots it. {@code page} names it for the script ({@code data-cm-page});
     * {@code attrs} is trusted markup (may be empty); {@code extra} names page files below {@code web/adm/} (css and js).
     */
    public static String root(String page, Role role, String attrs, String innerHtml, String... extra) {
        return "<style>" + css(extra) + "</style><div class=\"cm\" data-cm-page=\"" + M3.esc(page) + "\" data-role=\"" + role.key + "\""
                + (attrs == null || attrs.isEmpty() ? "" : " " + attrs) + ">" + innerHtml + "</div><script>" + js(extra) + "</script>";
    }

    /**
     * The header band: an organic badge with the page icon, eyebrow chips, one big thing ({@code bigHtml}: a number and a word, or a
     * headline), a one-sentence lead, actions, and stat tiles on the right. {@code shape} picks the badge's organic shape.
     */
    public static String hero(String icon, int shape, String eyebrowHtml, String bigHtml, String lead, String actionsHtml, String tilesHtml) {
        return hero("", null, icon, shape, eyebrowHtml, bigHtml, lead, actionsHtml, tilesHtml);
    }

    /**
     * The header band. {@code variant} gives a page its own composition: "" is the classic band with a badge, the number and four tiles
     * (shapes only in the far corners); "faces" shows the heads of the waiting people instead of the badge with the numbers as a strip below; "scale" shows two
     * sides of one case with a ledger row of numbers; "slim" is one low row so the list below is visible at once. {@code mediaHtml} replaces the badge.
     */
    public static String hero(String variant, String mediaHtml, String icon, int shape, String eyebrowHtml, String bigHtml, String lead, String actionsHtml, String tilesHtml) {
        boolean classic = variant == null || variant.isEmpty();
        StringBuilder b = new StringBuilder("<header class=\"cm-hero" + (classic ? "" : " cm-hero--" + variant) + " cm-rise\" style=\"--i:0\">");
        if (classic) {
            b.append("<div class=\"cm-hero-art\" aria-hidden=\"true\">")
                    .append(M3.shapeSvg(shape + 2, 240, "var(--art1)", "right:-150px;top:-170px"))
                    .append(M3.shapeSvg(shape + 1, 170, "var(--art2)", "left:-90px;bottom:-130px"))
                    .append("</div>");
        }
        b.append("<div class=\"cm-hero-main\">");
        if (mediaHtml != null) {
            b.append("<div class=\"cm-media\" aria-hidden=\"true\">").append(mediaHtml).append("</div>");
        } else {
            b.append("<div class=\"cm-badge\" aria-hidden=\"true\">").append(M3.shapeSvg(shape, 92, "var(--strong)", null)).append("<span class=\"mi\">").append(M3.esc(icon)).append("</span></div>");
        }
        b.append("<div class=\"cm-hero-text\">");
        if (eyebrowHtml != null && !eyebrowHtml.isEmpty()) {
            b.append("<div class=\"cm-eyebrow\">").append(eyebrowHtml).append("</div>");
        }
        b.append(bigHtml);
        if (lead != null && !lead.isEmpty()) {
            b.append("<p class=\"cm-lead\">").append(M3.esc(lead)).append("</p>");
        }
        if (actionsHtml != null && !actionsHtml.isEmpty()) {
            b.append("<div class=\"cm-hero-actions\">").append(actionsHtml).append("</div>");
        }
        b.append("</div></div>");
        if (tilesHtml != null && !tilesHtml.isEmpty()) {
            b.append(tilesHtml);
        }
        return b.append("</header>").toString();
    }

    /** Overlapping heads of up to five people (the waiting ones) and a "+n" bubble for the rest; an empty list gives a calm check mark. */
    public static String faceStack(List<String> names) {
        if (names.isEmpty()) {
            return "<span class=\"cm-stack\"><span class=\"cm-face cm-stack-empty\" style=\"--s:72px\"><span class=\"mi fill\">check</span></span></span>";
        }
        StringBuilder b = new StringBuilder("<span class=\"cm-stack\">");
        for (int i = 0; i < Math.min(5, names.size()); i++) {
            b.append("<span class=\"cm-stack-i\" style=\"--k:").append(i).append("\">").append(face(names.get(i), "", 64)).append("</span>");
        }
        if (names.size() > 5) {
            b.append("<span class=\"cm-stack-i cm-stack-more\" style=\"--k:5\">+").append(names.size() - 5).append("</span>");
        }
        return b.append("</span>").toString();
    }

    /** Two discs joined by a line: the ban on one side and the player's words on the other. */
    public static String scale(String leftIcon, String rightIcon) {
        return "<span class=\"cm-scale\"><span class=\"d l\"><span class=\"mi fill\">" + M3.esc(leftIcon) + "</span></span><i></i><span class=\"d r\"><span class=\"mi fill\">"
                + M3.esc(rightIcon) + "</span></span></span>";
    }

    /** A small helper line under a field. */
    public static String help(String text) {
        return "<div class=\"cm-help\">" + M3.esc(text) + "</div>";
    }

    /** A field with its helper line (one cell of a field row). */
    public static String cell(String fieldHtml, String helpText) {
        return "<div class=\"cm-fcell\">" + fieldHtml + help(helpText) + "</div>";
    }

    /** A number and its label, the focal point of the band. {@code live} marks the number so the script can update it. */
    public static String big(long number, String label, String liveKey) {
        return "<div class=\"cm-big\"><span class=\"cm-num\"" + (liveKey == null ? "" : " data-cm-live=\"" + M3.esc(liveKey) + "\"") + ">" + number
                + "</span><span class=\"cm-label\">" + M3.esc(label) + "</span></div>";
    }

    /** A headline word (for example "All caught up") as the focal point of the band. */
    public static String word(String text) {
        return "<div class=\"cm-big\"><span class=\"cm-word\">" + M3.esc(text) + "</span></div>";
    }

    /** The stat tiles of the band; each tile is made with {@link #tile}. */
    public static String tiles(String... tileHtml) {
        return "<div class=\"cm-tiles\" data-n=\"" + tileHtml.length + "\">" + String.join("", tileHtml) + "</div>";
    }

    public static String tile(String icon, String value, String label, String tone, String liveKey) {
        return "<div class=\"cm-tile\"" + (tone == null || tone.isEmpty() ? "" : " data-tone=\"" + tone + "\"") + "><span class=\"cm-tico\"><span class=\"mi\">" + M3.esc(icon)
                + "</span></span><div><b" + (liveKey == null ? "" : " data-cm-live=\"" + M3.esc(liveKey) + "\"") + ">" + M3.esc(value) + "</b><small>" + M3.esc(label) + "</small></div></div>";
    }

    /** A chip. {@code tone}: ok | warn | err | primary | secondary | tertiary | glass | neutral (empty). */
    public static String chip(String icon, String text, String tone) {
        return "<span class=\"cm-chip\"" + (tone == null || tone.isEmpty() ? "" : " data-tone=\"" + tone + "\"") + ">"
                + (icon == null || icon.isEmpty() ? "" : "<span class=\"mi\" aria-hidden=\"true\">" + M3.esc(icon) + "</span>") + M3.esc(text) + "</span>";
    }

    // ------------------------------------------------------------------ buttons and links

    /** {@code kind}: filled | tonal | danger | ok | text | glass | solid | icon (empty = neutral). {@code attrs} is trusted markup. */
    public static String button(String kind, String icon, String label, String attrs) {
        return "<button " + (attrs != null && attrs.contains("type=") ? "" : "type=\"submit\" ") + "class=\"cm-btn\" data-k=\"" + kind + "\""
                + (attrs == null || attrs.isEmpty() ? "" : " " + attrs) + ">" + (icon == null || icon.isEmpty() ? "" : "<span class=\"mi\" aria-hidden=\"true\">" + M3.esc(icon) + "</span>")
                + (label == null ? "" : "<span class=\"lbl\">" + M3.esc(label) + "</span>") + "</button>";
    }

    /** A button that carries a keyboard shortcut hint. */
    public static String keyButton(String kind, String icon, String label, String key, String attrs) {
        return "<button " + (attrs != null && attrs.contains("type=") ? "" : "type=\"submit\" ") + "class=\"cm-btn\" data-k=\"" + kind + "\" data-cm-key=\"" + M3.esc(key) + "\""
                + (attrs == null || attrs.isEmpty() ? "" : " " + attrs) + "><span class=\"mi\" aria-hidden=\"true\">" + M3.esc(icon) + "</span><span class=\"lbl\">" + M3.esc(label)
                + "</span><span class=\"cm-kbd\" aria-hidden=\"true\">" + M3.esc(key) + "</span></button>";
    }

    public static String link(String kind, String icon, String label, String href, String attrs) {
        return "<a class=\"cm-btn\" data-k=\"" + kind + "\" href=\"" + M3.esc(href) + "\"" + (attrs == null || attrs.isEmpty() ? "" : " " + attrs) + ">"
                + (icon == null || icon.isEmpty() ? "" : "<span class=\"mi\" aria-hidden=\"true\">" + M3.esc(icon) + "</span>") + "<span class=\"lbl\">" + M3.esc(label) + "</span></a>";
    }

    /** A copy button for {@code text} (the panel's own copy handler shows the toast). */
    public static String copyButton(String kind, String text) {
        return button(kind, "content_copy", "Copy", "type=\"button\" data-m3-copy=\"" + M3.esc(text) + "\"");
    }

    // ------------------------------------------------------------------ tabs

    public static String tabs(List<Tab> tabs, String active) {
        StringBuilder b = new StringBuilder("<nav class=\"cm-tabs cm-rise\" role=\"tablist\" style=\"--i:1\">");
        for (Tab t : tabs) {
            boolean on = t.id().equals(active);
            b.append("<a class=\"cm-tab\" role=\"tab\" href=\"#").append(M3.esc(t.id())).append("\" data-cm-tab=\"").append(M3.esc(t.id())).append("\" aria-selected=\"").append(on).append("\">")
                    .append("<span class=\"mi\" aria-hidden=\"true\">").append(M3.esc(t.icon())).append("</span>").append(M3.esc(t.label()));
            if (t.count() >= 0) {
                b.append("<span class=\"n\"").append(t.hot() && t.count() > 0 ? " data-hot" : "").append(" data-cm-live=\"tab-").append(M3.esc(t.id())).append("\">").append(t.count()).append("</span>");
            }
            b.append("</a>");
        }
        return b.append("</nav>").toString();
    }

    /** A tab panel. {@code hidden} panels are hidden by the script once it runs (without it every panel stays visible). */
    public static String panel(String id, boolean hidden, String innerHtml) {
        return "<section class=\"cm-panel\" id=\"cm-" + M3.esc(id) + "\" data-cm-panel=\"" + M3.esc(id) + "\" role=\"tabpanel\"" + (hidden ? " data-cm-later" : "") + ">" + innerHtml + "</section>";
    }

    // ------------------------------------------------------------------ people

    /** A player's face. Starts as a silhouette; the panel's head loader ({@code data-m3-head}) fills in the skin face when one is found. */
    public static String face(String name, String uuid, int size) {
        String n = name == null ? "" : name;
        return "<span class=\"cm-face\" style=\"--s:" + size + "px\"><span class=\"mi fill\" aria-hidden=\"true\">person</span><img data-m3-head=\"" + M3.esc(n) + "\" data-m3-uuid=\""
                + M3.esc(uuid == null ? "" : uuid) + "\" data-m3-size=\"" + (size > 48 ? 128 : 64) + "\" alt=\"\" loading=\"lazy\"></span>";
    }

    /** Relative time that the script keeps fresh; the stamp is the fallback text and the tooltip. */
    public static String time(long millis) {
        if (millis <= 0) {
            return "<time>-</time>";
        }
        String stamp = M3.esc(AdminUi.stamp(millis));
        return "<time data-cm-ago=\"" + millis + "\" datetime=\"" + java.time.Instant.ofEpochMilli(millis) + "\" title=\"" + stamp + "\">" + stamp + "</time>";
    }

    // ------------------------------------------------------------------ states

    /** An empty state: three organic shapes, an icon, one sentence and an action. */
    public static String empty(String icon, String title, String text, String actionsHtml) {
        return "<div class=\"cm-empty\"><div class=\"art\" aria-hidden=\"true\">" + M3.shapeSvg(3, 56, "var(--soft)", null) + M3.shapeSvg(5, 44, "var(--tc)", null)
                + "<div class=\"core\">" + M3.shapeSvg(1, 74, "var(--strong)", null) + "<span class=\"mi\">" + M3.esc(icon) + "</span></div></div>"
                + "<h3>" + M3.esc(title) + "</h3>" + (text == null || text.isEmpty() ? "" : "<p>" + M3.esc(text) + "</p>")
                + (actionsHtml == null || actionsHtml.isEmpty() ? "" : "<div class=\"acts\">" + actionsHtml + "</div>") + "</div>";
    }

    // ------------------------------------------------------------------ cards and settings parts

    public static String card(String icon, String title, String sub, String bodyHtml) {
        return "<section class=\"cm-card\"><header><span class=\"ico\"><span class=\"mi\" aria-hidden=\"true\">" + M3.esc(icon) + "</span></span><div class=\"txt\"><h3>" + M3.esc(title) + "</h3>"
                + (sub == null || sub.isEmpty() ? "" : "<p>" + M3.esc(sub) + "</p>") + "</div></header>" + bodyHtml + "</section>";
    }

    /** A row with a switch (a real checkbox, value {@code 1}) and an icon. */
    public static String switchRow(String name, String icon, String label, String hint, boolean on, boolean disabled) {
        return "<label class=\"cm-sw\"><span class=\"ico\"><span class=\"mi\" aria-hidden=\"true\">" + M3.esc(icon) + "</span></span><span class=\"txt\"><b>" + M3.esc(label) + "</b>"
                + (hint == null || hint.isEmpty() ? "" : "<small>" + M3.esc(hint) + "</small>") + "</span><input type=\"checkbox\" role=\"switch\" name=\"" + M3.esc(name) + "\" value=\"1\""
                + (on ? " checked" : "") + (disabled ? " disabled" : "") + "><span class=\"tr\" aria-hidden=\"true\"></span></label>";
    }

    /** A connected radio group. {@code options}: {value, label}. */
    public static String segs(String name, String[][] options, String current, boolean disabled) {
        StringBuilder b = new StringBuilder("<div class=\"cm-segs\" role=\"radiogroup\">");
        for (String[] o : options) {
            b.append("<label><input type=\"radio\" name=\"").append(M3.esc(name)).append("\" value=\"").append(M3.esc(o[0])).append("\"").append(o[0].equals(current) ? " checked" : "")
                    .append(disabled ? " disabled" : "").append("><span>").append(M3.esc(o[1])).append("</span></label>");
        }
        return b.append("</div>").toString();
    }

    /**
     * A list of single-line values (questions, reasons) in one textarea, one per line. The script shows it as rows with add and remove
     * buttons and writes the lines back; without the script the textarea stays as it is.
     */
    public static String lines(String name, String label, List<String> values, int max, int width, String placeholder, boolean disabled) {
        return "<div data-cm-lines data-max=\"" + max + "\" data-width=\"" + width + "\" data-placeholder=\"" + M3.esc(placeholder) + "\"" + (disabled ? " data-disabled" : "") + ">"
                + "<label class=\"cm-lbl\" style=\"display:block;margin-bottom:6px\">" + M3.esc(label) + "</label>"
                + "<textarea name=\"" + M3.esc(name) + "\" rows=\"" + Math.min(8, Math.max(3, values.size() + 1)) + "\" maxlength=\"" + (max * (width + 1)) + "\" style=\"width:100%;border-radius:14px;"
                + "border:1px solid var(--ol);background:transparent;color:var(--on);padding:10px 14px;font:inherit;outline:none\"" + (disabled ? " disabled" : "") + ">"
                + M3.esc(String.join("\n", values)) + "</textarea></div>";
    }

    /** The sticky bar at the end of a settings form. */
    public static String saveBar(boolean admin) {
        if (!admin) {
            return "<div class=\"cm-ro\"><span class=\"mi\">lock</span>Only the main admin can change these settings.</div>";
        }
        return "<div class=\"cm-savebar\" data-cm-savebar data-state=\"clean\"><span class=\"txt\"><span class=\"mi\" aria-hidden=\"true\">edit_note</span><span data-cm-savetext>Unsaved changes</span></span>"
                + button("text", "undo", "Discard", "type=\"button\" data-cm-discard") + button("filled", "save", "Save settings", "data-cm-save") + "</div>";
    }

    /** Escaped text with line breaks kept; http(s) addresses become links that open in a new tab. */
    public static String linkify(String text) {
        String esc = M3.esc(text == null ? "" : text);
        Matcher m = URL.matcher(esc);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String url = m.group();
            String trail = "";
            while (!url.isEmpty() && ".,;:!?)".indexOf(url.charAt(url.length() - 1)) >= 0) {
                trail = url.charAt(url.length() - 1) + trail;
                url = url.substring(0, url.length() - 1);
            }
            m.appendReplacement(out, Matcher.quoteReplacement("<a href=\"" + url + "\" target=\"_blank\" rel=\"noopener noreferrer\">" + url + "</a>" + trail));
        }
        m.appendTail(out);
        return out.toString();
    }

    /** A short sentence for a count, for example "3 waiting". */
    public static String plural(long n, String one, String many) {
        return n + " " + (n == 1 ? one : many);
    }
}
