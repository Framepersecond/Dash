package dash.adm;

import dash.web.M3;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * Markup pieces of the security pages. Every piece uses the {@code sx-*} classes of {@code web/adm/sec-*.css}; nothing here
 * carries inline styling beyond a CSS variable. Parameters named {@code ...Html} are inserted as they are (callers escape
 * them with {@link M3#esc}); every other text is escaped here. Platform free.
 */
public final class SecUi {
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter STAMP_SECONDS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'UTC'").withZone(ZoneOffset.UTC);

    private SecUi() {
    }

    // ------------------------------------------------------------------ frame

    /** Opens the page root; {@code page} is a short name the styles and scripts can hook on. Close with {@link #close()}. */
    public static String open(String page) {
        return SecAssets.tags() + "<div class=\"sx sxp-" + attr(page) + "\" data-sx=\"" + attr(page) + "\">";
    }

    public static String close() {
        return "</div>";
    }

    /** Wraps an already built body into a full page: assets, root, body. */
    public static String page(String page, String bodyHtml) {
        return open(page) + bodyHtml + close();
    }

    // ------------------------------------------------------------------ hero

    /**
     * The header band of a page: a shape badge with the icon, small eyebrow, big statement, one sentence, actions on the left;
     * {@code asideHtml} (stat tiles, a score ring) on the right. {@code tone}: ok | warn | err | info | sec | tert.
     */
    public static String hero(String tone, String icon, int shape, String eyebrow, String title, String leadHtml, String actionsHtml,
            String asideHtml) {
        String art = ART_HINT.get();
        boolean slim = SLIM_HINT.get();
        ART_HINT.remove();
        SLIM_HINT.remove();
        String artHtml = art == null ? "" : SecArt.svg(art);
        boolean hasArt = !artHtml.isEmpty() && !slim;
        StringBuilder b = new StringBuilder(1_400);
        b.append("<section class=\"sx-hero").append(hasArt ? " has-art" : "").append(slim ? " slim" : "").append("\" data-tone=\"").append(attr(tone)).append("\">")
                .append("<div class=\"sx-hero-main\">")
                .append("<div class=\"sx-hero-head\">").append(badge(icon, shape)).append("<div class=\"sx-eyebrow\">").append(M3.esc(eyebrow)).append("</div></div>")
                .append("<h1 class=\"sx-title\">").append(M3.esc(title)).append("</h1>");
        if (leadHtml != null && !leadHtml.isEmpty()) {
            b.append("<p class=\"sx-lead\">").append(leadHtml).append("</p>");
        }
        if (actionsHtml != null && !actionsHtml.isEmpty()) {
            b.append("<div class=\"sx-actions\">").append(actionsHtml).append("</div>");
        }
        b.append("</div>");
        if (asideHtml != null && !asideHtml.isEmpty()) {
            b.append("<div class=\"sx-hero-aside\">").append(asideHtml).append("</div>");
        }
        if (hasArt) {
            b.append("<div class=\"sx-hero-art\" aria-hidden=\"true\">").append(artHtml).append("</div>");
        }
        return b.append("</section>").toString();
    }

    private static final ThreadLocal<String> ART_HINT = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> SLIM_HINT = ThreadLocal.withInitial(() -> Boolean.FALSE);

    /** The next {@link #hero} gets this illustration on its right (see {@link SecArt#KINDS}); it is hidden on narrow screens. */
    public static void heroArt(String kind) {
        ART_HINT.set(kind);
    }

    /** The next {@link #hero} is a slim header row, so the content below it comes first. */
    public static void heroSlim() {
        SLIM_HINT.set(Boolean.TRUE);
    }

    /** A switch (a labelled checkbox drawn as a track and a thumb). The input is hidden by class, not by style, and never dimmed. */
    public static String switchRow(String name, String value, boolean checked, boolean disabled, String labelHtml) {
        return "<label class=\"sx-swrow\"><span class=\"sx-sw\"><input type=\"checkbox\" name=\"" + attr(name) + "\" value=\"" + attr(value) + "\""
                + (checked ? " checked" : "") + (disabled ? " disabled" : "") + "><i></i></span><span class=\"tx\">" + labelHtml + "</span></label>";
    }

    /** A cookie-shaped tile with a filled icon, in the tone of its parent. */
    public static String badge(String icon, int shape) {
        return "<div class=\"sx-badge\" aria-hidden=\"true\">" + blob(shape, null) + "<span class=\"material-symbols-rounded\">" + attr(icon) + "</span></div>";
    }

    /** One of the five organic shapes the page defines once ({@link M3#shapeDefs()}), filled with the current tone. */
    public static String blob(int shape, String cls) {
        return "<svg viewBox=\"0 0 100 100\" aria-hidden=\"true\"" + (cls == null ? "" : " class=\"" + attr(cls) + "\"") + "><use href=\"#m3s" + Math.floorMod(shape, 5) + "\"></use></svg>";
    }

    /** A number tile for the hero (or a card): big value, small label; {@code tone} may be empty. */
    public static String stat(String value, String label, String tone) {
        return "<div class=\"sx-stat\"" + (tone == null || tone.isEmpty() ? "" : " data-tone=\"" + attr(tone) + "\"") + "><b>" + M3.esc(value) + "</b><span>" + M3.esc(label) + "</span></div>";
    }

    /** A stat tile that links somewhere (the whole tile is the target). */
    public static String statLink(String value, String label, String tone, String href) {
        return "<a class=\"sx-stat\" href=\"" + attr(href) + "\" data-m3-soft" + (tone == null || tone.isEmpty() ? "" : " data-tone=\"" + attr(tone) + "\"") + "><b>" + M3.esc(value) + "</b><span>" + M3.esc(label) + "</span></a>";
    }

    /** A progress ring (0..100) that fills when the page is shown; the centre carries {@code value} and a small {@code caption}. */
    public static String ring(int percent, String value, String caption, int size) {
        int p = Math.max(0, Math.min(100, percent));
        return "<div class=\"sx-ring\" style=\"--sz:" + size + "px;--v:" + p + "\" data-sx-ring role=\"img\" aria-label=\"" + attr(value + " " + caption) + "\"><svg viewBox=\"0 0 120 120\" aria-hidden=\"true\">"
                + "<circle class=\"trk\" cx=\"60\" cy=\"60\" r=\"52\" pathLength=\"100\"></circle><circle class=\"bar\" cx=\"60\" cy=\"60\" r=\"52\" pathLength=\"100\"></circle></svg>"
                + "<div class=\"mid\"><b data-sx-count=\"" + p + "\">" + M3.esc(value) + "</b><small>" + M3.esc(caption) + "</small></div></div>";
    }

    // ------------------------------------------------------------------ cards, chips, buttons

    /**
     * A card with an icon tile, a heading, optional chips on the right and the body. {@code tone} tints the icon tile
     * (ok | warn | err | info | sec | tert, empty = primary).
     */
    public static String card(String icon, String title, String tone, String chipsHtml, String bodyHtml) {
        return card(icon, title, tone, chipsHtml, bodyHtml, "");
    }

    public static String card(String icon, String title, String tone, String chipsHtml, String bodyHtml, String extraClass) {
        return "<section class=\"sx-card" + (extraClass == null || extraClass.isEmpty() ? "" : " " + attr(extraClass)) + "\"><header class=\"sx-head\"><span class=\"sx-ico\""
                + (tone == null || tone.isEmpty() ? "" : " data-tone=\"" + attr(tone) + "\"") + "><span class=\"material-symbols-rounded\" aria-hidden=\"true\">" + attr(icon) + "</span></span>"
                + "<h2>" + M3.esc(title) + "</h2>" + (chipsHtml == null ? "" : chipsHtml) + "</header>" + (bodyHtml == null ? "" : bodyHtml) + "</section>";
    }

    public static String chip(String text, String tone) {
        return "<span class=\"sx-chip\" data-tone=\"" + attr(tone == null || tone.isEmpty() ? "neutral" : tone) + "\">" + M3.esc(text) + "</span>";
    }

    public static String chip(String icon, String text, String tone) {
        return "<span class=\"sx-chip\" data-tone=\"" + attr(tone == null || tone.isEmpty() ? "neutral" : tone) + "\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">"
                + attr(icon) + "</span>" + M3.esc(text) + "</span>";
    }

    /** A chip with a coloured status dot in front. */
    public static String dotChip(String text, String tone) {
        return "<span class=\"sx-chip dot\" data-tone=\"" + attr(tone == null || tone.isEmpty() ? "neutral" : tone) + "\">" + M3.esc(text) + "</span>";
    }

    /** Button; {@code kind}: filled | tonal | outline | text | danger | warn. {@code attrs} is raw (for example {@code M3.confirm(...)}). */
    public static String button(String kind, String icon, String label, String attrs) {
        String a = attrs == null ? "" : attrs;
        return "<button " + (a.contains("type=") ? "" : "type=\"submit\" ") + "class=\"sx-btn " + attr(kind) + (label == null || label.isEmpty() ? " icon" : "") + "\" " + a + ">"
                + (icon == null || icon.isEmpty() ? "" : "<span class=\"material-symbols-rounded\" aria-hidden=\"true\">" + attr(icon) + "</span>")
                + (label == null ? "" : M3.esc(label)) + "</button>";
    }

    public static String smallButton(String kind, String icon, String label, String attrs) {
        return button(kind + " sm", icon, label, attrs);
    }

    /** Link styled as a button; soft navigation unless {@code attrs} says otherwise. */
    public static String link(String kind, String icon, String label, String href, String attrs) {
        String a = attrs == null ? "" : attrs;
        return "<a class=\"sx-btn " + attr(kind) + (label == null || label.isEmpty() ? " icon" : "") + "\" href=\"" + attr(href) + "\" " + (a.contains("download") || a.contains("target=") || a.contains("data-m3-full") ? "" : "data-m3-soft ") + a + ">"
                + (icon == null || icon.isEmpty() ? "" : "<span class=\"material-symbols-rounded\" aria-hidden=\"true\">" + attr(icon) + "</span>")
                + (label == null ? "" : M3.esc(label)) + "</a>";
    }

    /** Outlined text field with the notched label; {@code controlHtml} is an input, select or textarea. */
    public static String field(String label, String controlHtml) {
        return "<label class=\"sx-field\"><span class=\"lb\">" + M3.esc(label) + "</span>" + controlHtml + "</label>";
    }

    /** A password field with a show/hide button. */
    public static String passwordField(String label, String name, String extraAttrs) {
        return "<label class=\"sx-field has-reveal\"><span class=\"lb\">" + M3.esc(label) + "</span><input type=\"password\" name=\"" + attr(name)
                + "\" required autocomplete=\"current-password\" maxlength=\"256\" " + (extraAttrs == null ? "" : extraAttrs) + ">"
                + "<button type=\"button\" class=\"reveal\" data-sx-reveal aria-label=\"Show password\" title=\"Show password\"><span class=\"material-symbols-rounded\">visibility</span></button></label>";
    }

    /** Inline notice; {@code tone}: ok | warn | err | info. {@code textHtml} is raw. */
    public static String note(String tone, String icon, String textHtml) {
        String role = "err".equals(tone) ? "alert" : "status";
        return "<div class=\"sx-ban\" data-tone=\"" + attr(tone) + "\" role=\"" + role + "\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">" + attr(icon) + "</span><div>" + textHtml + "</div></div>";
    }

    /** Empty state: two shapes and an icon, one sentence and (optionally) one action. */
    public static String empty(String icon, String title, String body, String actionHtml) {
        return "<div class=\"sx-empty\" data-tone=\"info\"><div class=\"art\" aria-hidden=\"true\">" + blob(0, "a") + blob(3, "b") + blob(1, "c")
                + "<span class=\"material-symbols-rounded\">" + attr(icon) + "</span></div><h3>" + M3.esc(title) + "</h3>"
                + (body == null || body.isEmpty() ? "" : "<p>" + M3.esc(body) + "</p>") + (actionHtml == null ? "" : actionHtml) + "</div>";
    }

    /** A plain list row: icon, bold title, small subtitle, trailing content. {@code titleHtml}/{@code subHtml}/{@code endHtml} are raw. */
    public static String li(String icon, String titleHtml, String subHtml, String endHtml) {
        return "<div class=\"sx-li\">" + (icon == null || icon.isEmpty() ? "" : "<span class=\"material-symbols-rounded\" aria-hidden=\"true\">" + attr(icon) + "</span>")
                + "<div class=\"tx\"><b>" + titleHtml + "</b>" + (subHtml == null || subHtml.isEmpty() ? "" : "<small>" + subHtml + "</small>") + "</div>"
                + (endHtml == null || endHtml.isEmpty() ? "" : "<div class=\"end\">" + endHtml + "</div>") + "</div>";
    }

    /**
     * The danger-zone pattern: a collapsible, red-tinted block that holds the one action that cannot be undone (typed confirms and
     * dialogs of the action stay as they are). {@code open} keeps it unfolded.
     */
    public static String danger(String title, String descriptionHtml, String bodyHtml, boolean open) {
        return "<details class=\"sx-danger\"" + (open ? " open" : "") + "><summary><span class=\"material-symbols-rounded\" aria-hidden=\"true\">warning</span>" + M3.esc(title)
                + "<span class=\"material-symbols-rounded chev\" aria-hidden=\"true\">expand_more</span></summary><div class=\"body\">"
                + (descriptionHtml == null || descriptionHtml.isEmpty() ? "" : "<p class=\"sx-note\">" + descriptionHtml + "</p>") + bodyHtml + "</div></details>";
    }

    // ------------------------------------------------------------------ time

    /** A moment as text: the machine value for the page script ("3 minutes ago") and the exact stamp as fallback and tooltip. */
    public static String time(long millis) {
        if (millis <= 0) {
            return "unknown";
        }
        String exact = STAMP.format(Instant.ofEpochMilli(millis));
        return "<time datetime=\"" + Instant.ofEpochMilli(millis) + "\" data-sx-ago=\"" + millis + "\" title=\"" + exact + "\">" + exact + "</time>";
    }

    public static String stamp(long millis) {
        return STAMP.format(Instant.ofEpochMilli(millis));
    }

    public static String stampSeconds(long millis) {
        return STAMP_SECONDS.format(Instant.ofEpochMilli(millis));
    }

    // ------------------------------------------------------------------ small helpers

    /** An attribute value (escaped; no markup). */
    public static String attr(String text) {
        return M3.esc(text == null ? "" : text);
    }

    /** "1 session" / "3 sessions". */
    public static String plural(long n, String one, String many) {
        return n + " " + (n == 1 ? one : many);
    }

    public static String lower(String text) {
        return text == null ? "" : text.toLowerCase(Locale.ROOT);
    }
}
