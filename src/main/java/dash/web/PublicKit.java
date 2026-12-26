package dash.web;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * Building blocks of the pages for anonymous visitors (report, support, and the pages that follow: whitelist application, ban
 * appeal, status). One kit, one look: every page picks a tonal {@link Role} and gets its own composition from the same
 * parts, instead of the same card with another icon.
 *
 * <h2>How a page is built</h2>
 * <pre>
 *   String body = PublicKit.hero(icon, new int[] {0, 3, 1}, chips, "Title", "Lead", sideHtml)
 *               + PublicKit.section(1, "Who?", "Hint", fieldsHtml) + ...;
 *   return PublicKit.page("Title", PublicKit.Role.ERROR, "report", body);
 * </pre>
 * {@link #page} wraps the body in the signed-out frame of the panel ({@code PublicUi.page}), loads {@code kit.css} / {@code kit.js}
 * and the page's own {@code web/pub/<name>.css|js} (see {@link BundledPublic}: content-hash assets, served by the panel and by
 * the public website).
 *
 * <h2>The parts</h2>
 * <ul>
 * <li>{@link #hero}: gradient band with a shape-morphing {@link #badge}, eyebrow chips, large headline, optional side card.</li>
 * <li>{@link #chip} / {@link #countdown}: tonal chips (a link that expires counts down live).</li>
 * <li>{@link #identity}: "who is this for" card with the player's face, a locked or editable name and chips.</li>
 * <li>{@link #head}: a player's face. Starts as a silhouette; {@code PublicKit.head(el, url)} in kit.js loads the real face from a
 * JSON endpoint of the page (see {@code dash.community.PublicHeads}).</li>
 * <li>{@link #section}: numbered form section (a spine of steps), {@link #input} / {@link #textarea} / {@link #field}: outlined
 * fields with live character counter.</li>
 * <li>{@link #tiles} (big selectable tiles with icons) and {@link #choices} (compact pills): native radio groups, keyboard and
 * no-script safe.</li>
 * <li>{@link #timeline} (vertical or {@code row}), {@link #stepper} (You -> Rules -> Send skeleton with panes), {@link #help}
 * (tips box), {@link #notice}, {@link #card}, {@link #success} (animated check, ticket number, next steps), {@link #button}.</li>
 * </ul>
 *
 * <h2>Rules</h2>
 * Every text parameter is plain text and escaped here; parameters named {@code ...Html} must already be safe markup built with these
 * methods. Texts are English (the page translator and {@code de.json} translate them at runtime, also those set by kit.js).
 * All motion respects {@code prefers-reduced-motion}. Nothing here carries an admin link, a session or panel data. Platform free.
 */
public final class PublicKit {

    /** The tonal role of a page: hero colour, selected states and accents follow it. */
    public enum Role {
        PRIMARY("primary"), SECONDARY("secondary"), TERTIARY("tertiary"), ERROR("error"),
        /** Status colours (the status page morphs between them): green, amber, calm blue, red. */
        OK("ok"), WARN("warn"), INFO("info"), DANGER("danger");

        private final String key;

        Role(String key) {
            this.key = key;
        }
    }

    /** Chip and notice colour. */
    public enum Tone {
        NEUTRAL("neutral"), OK("ok"), WARN("warn"), ERROR("error"), PRIMARY("primary"), SECONDARY("secondary"), TERTIARY("tertiary"),
        /** Translucent chip for use on a hero band. */
        GLASS("glass");

        private final String key;

        Tone(String key) {
            this.key = key;
        }
    }

    /** State of a timeline entry. */
    public enum State {
        DONE, NOW, NEXT
    }

    /** One selectable tile or pill: submitted {@code value}, Material icon name, title and a short hint (may be empty). */
    public record Option(String value, String icon, String title, String hint) {
    }

    /** One entry of a timeline. */
    public record Step(String icon, String title, String text, State state) {
    }

    private PublicKit() {
    }

    // ------------------------------------------------------------------ page

    /**
     * A complete document. {@code pageName} names the page's own files ({@code web/pub/<pageName>.css|js}, may be empty) and the
     * root class ({@code pk-<pageName>}); {@code innerHtml} is the content inside the root.
     */
    public static String page(String title, Role role, String pageName, String innerHtml) {
        return page(title, role, pageName, innerHtml, "");
    }

    /** {@code rootAttrs} is trusted markup added to the root element (for example {@code data-mood="ok"}). */
    public static String page(String title, Role role, String pageName, String innerHtml, String rootAttrs) {
        String name = pageName == null ? "" : pageName.replaceAll("[^a-z0-9-]", "");
        String doc = dash.community.PublicUi.page(title, "<div class=\"pk" + (name.isEmpty() ? "" : " pk-" + name)
                + "\" data-role=\"" + role.key + "\"" + (rootAttrs == null || rootAttrs.isEmpty() ? "" : " " + rootAttrs) + ">" + JS_FLAG + innerHtml + "</div>");
        String tags = name.isEmpty() ? BundledPublic.headTags("kit") : BundledPublic.headTags("kit", name);
        int end = doc.indexOf("</head>");
        return end < 0 ? doc : doc.substring(0, end) + tags + doc.substring(end);
    }

    /**
     * Marks the document as "script runs" before the first paint, so a page can show its enhanced layout (one step of a wizard at a
     * time) without a flash and still show everything when scripts are off. If kit.js never arrives, the mark is taken back.
     */
    private static final String JS_FLAG = "<script>(function(d){d.classList.add('pk-js');setTimeout(function(){if(!window.PublicKit){d.classList.remove('pk-js');}},5000);})(document.documentElement);</script>";

    // ------------------------------------------------------------------ hero and badge

    /**
     * The page's first band. {@code shapes} are the design shape numbers the badge morphs between (at least two), {@code eyebrowHtml}
     * a row of chips above the headline, {@code sideHtml} an optional card on the right (for example an {@link #identity}).
     */
    public static String hero(String icon, int[] shapes, String eyebrowHtml, String title, String lead, String sideHtml) {
        return hero(icon, shapes, eyebrowHtml, title, lead, sideHtml, "", "");
    }

    /**
     * Like {@link #hero(String, int[], String, String, String, String)} with {@code extraArtHtml} (trusted markup, for example an
     * SVG motif) added to the layered background, and {@code heroClass} (space separated, may be empty) added to the band.
     */
    public static String hero(String icon, int[] shapes, String eyebrowHtml, String title, String lead, String sideHtml, String extraArtHtml, String heroClass) {
        StringBuilder b = new StringBuilder("<header class=\"pk-hero pk-rise" + (heroClass == null || heroClass.isEmpty() ? "" : " " + M3.esc(heroClass)) + "\" style=\"--i:0\">");
        b.append("<div class=\"pk-hero-art\" aria-hidden=\"true\">")
                .append(M3.shapeSvg(2, 340, "var(--pk-art-1)", "right:-90px;top:-130px"))
                .append(M3.shapeSvg(1, 220, "var(--pk-art-2)", "left:-70px;bottom:-110px"))
                .append(M3.shapeSvg(4, 120, "var(--pk-art-1)", "right:36%;bottom:-54px;opacity:.35"))
                .append(extraArtHtml == null ? "" : extraArtHtml)
                .append("</div>");
        b.append("<div class=\"pk-hero-main\">").append(badge(icon, shapes, 96))
                .append("<div class=\"pk-hero-text\">");
        if (eyebrowHtml != null && !eyebrowHtml.isEmpty()) {
            b.append("<div class=\"pk-eyebrow\">").append(eyebrowHtml).append("</div>");
        }
        b.append("<h1>").append(M3.esc(title)).append("</h1>");
        if (lead != null && !lead.isEmpty()) {
            b.append("<p>").append(M3.esc(lead)).append("</p>");
        }
        b.append("</div></div>");
        if (sideHtml != null && !sideHtml.isEmpty()) {
            b.append("<div class=\"pk-hero-side\">").append(sideHtml).append("</div>");
        }
        return b.append("</header>").toString();
    }

    /** A shape with an icon on it. With script the shape morphs slowly through {@code shapes}; without, it is the first one. */
    public static String badge(String icon, int[] shapes, int size) {
        StringBuilder ids = new StringBuilder();
        for (int shape : shapes) {
            ids.append(ids.length() == 0 ? "" : ",").append(Math.floorMod(shape, 5));
        }
        int first = shapes.length == 0 ? 0 : Math.floorMod(shapes[0], 5);
        return "<div class=\"pk-badge\" data-pk-morph=\"" + ids + "\" style=\"--s:" + size + "px\"><svg viewBox=\"0 0 100 100\" aria-hidden=\"true\"><use href=\"#m3s"
                + first + "\"></use></svg><span class=\"material-symbols-rounded\" aria-hidden=\"true\">" + M3.esc(icon) + "</span></div>";
    }

    // ------------------------------------------------------------------ chips

    /** A tonal chip; {@code icon} may be empty. */
    public static String chip(String icon, String text, Tone tone) {
        return "<span class=\"pk-chip\" data-tone=\"" + tone.key + "\">"
                + (icon == null || icon.isEmpty() ? "" : "<span class=\"material-symbols-rounded\" aria-hidden=\"true\">" + M3.esc(icon) + "</span>")
                + M3.esc(text) + "</span>";
    }

    /**
     * A chip with a fixed label and a value that is not translated ("Filed as" + a player name): the two parts are separate
     * text nodes, so the label is translated and the value stays as it is.
     */
    public static String chipValue(String icon, String label, String value, Tone tone) {
        return "<span class=\"pk-chip\" data-tone=\"" + tone.key + "\">"
                + (icon == null || icon.isEmpty() ? "" : "<span class=\"material-symbols-rounded\" aria-hidden=\"true\">" + M3.esc(icon) + "</span>")
                + "<span>" + M3.esc(label) + "</span><b class=\"pk-chip-value\">" + M3.esc(value) + "</b></span>";
    }

    /** A chip that counts down to {@code expiresAtMillis} in the browser ("27 min left"). */
    public static String countdown(long expiresAtMillis, Tone tone) {
        long minutes = Math.max(0, (expiresAtMillis - System.currentTimeMillis() + 59_999L) / 60_000L);
        return "<span class=\"pk-chip\" data-tone=\"" + tone.key + "\" data-pk-expires=\"" + expiresAtMillis
                + "\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">schedule</span><span data-pk-label>"
                + (minutes > 120 ? (minutes / 60) + " h left" : minutes + " min left") + "</span></span>";
    }

    // ------------------------------------------------------------------ player head and identity

    /**
     * A player's face. {@code srcUrl} (may be empty) is a JSON endpoint kit.js loads on its own; leave it empty to drive the
     * element yourself with {@code PublicKit.head(el, url)}.
     */
    public static String head(int size, String srcUrl, String extraAttrs) {
        return "<div class=\"pk-head\" style=\"--s:" + size + "px\""
                + (srcUrl == null || srcUrl.isEmpty() ? "" : " data-pk-head-url=\"" + M3.esc(srcUrl) + "\"")
                + (extraAttrs == null || extraAttrs.isEmpty() ? "" : " " + extraAttrs)
                + "><span class=\"material-symbols-rounded\" aria-hidden=\"true\">person</span></div>";
    }

    /**
     * "Who is this for": the player's face and name. {@code locked} shows the name as fixed (a lock), otherwise an input named
     * {@code inputName} prefilled with it. {@code chipsHtml} (verified, operator, ...) and a one-line {@code hint} go below.
     */
    public static String identity(String label, String name, boolean locked, String inputName, String headUrl, String chipsHtml, String hint) {
        StringBuilder b = new StringBuilder("<div class=\"pk-id\">");
        b.append(head(76, headUrl, null));
        b.append("<div class=\"pk-id-body\"><div class=\"pk-id-label\">").append(M3.esc(label)).append("</div>");
        if (locked) {
            b.append("<div class=\"pk-id-name\"><span>").append(M3.esc(name)).append("</span><span class=\"material-symbols-rounded\" role=\"img\" aria-label=\"Locked\">lock</span></div>");
        } else {
            b.append("<input class=\"pk-id-input\" name=\"").append(M3.esc(inputName)).append("\" value=\"").append(M3.esc(name))
                    .append("\" maxlength=\"16\" autocomplete=\"off\" autocapitalize=\"off\" spellcheck=\"false\" aria-label=\"").append(M3.esc(label)).append("\">");
        }
        if (chipsHtml != null && !chipsHtml.isEmpty()) {
            b.append("<div class=\"pk-id-chips\">").append(chipsHtml).append("</div>");
        }
        if (hint != null && !hint.isEmpty()) {
            b.append("<div class=\"pk-id-hint\">").append(M3.esc(hint)).append("</div>");
        }
        return b.append("</div></div>").toString();
    }

    // ------------------------------------------------------------------ form parts

    /** A numbered section of a form; {@code index} drives the stagger-in. */
    public static String section(int number, String title, String hint, String bodyHtml) {
        return "<section class=\"pk-sec pk-rise\" style=\"--i:" + (number + 1) + "\"><span class=\"pk-num\" aria-hidden=\"true\">" + number + "</span>"
                + "<div><h2>" + M3.esc(title) + "</h2>" + (hint == null || hint.isEmpty() ? "" : "<p class=\"pk-sec-hint\">" + M3.esc(hint) + "</p>")
                + "</div><div class=\"pk-sec-body\">" + bodyHtml + "</div></section>";
    }

    /** An outlined field. {@code controlHtml} is a bare input/textarea; {@code footHtml} (a hint, a counter) goes under it. */
    public static String field(String label, String controlHtml, String footHtml) {
        return "<div><label class=\"pk-field\"><span>" + M3.esc(label) + "</span>" + controlHtml + "</label>"
                + (footHtml == null || footHtml.isEmpty() ? "" : "<div class=\"pk-field-hint\">" + footHtml + "</div>") + "</div>";
    }

    /** A one-line text field ({@code attrs} is raw, trusted markup, for example {@code id="x" inputmode="url"}). */
    public static String input(String name, String label, String value, int max, boolean required, String placeholder, String attrs, String hint) {
        return field(label, "<input name=\"" + M3.esc(name) + "\" value=\"" + M3.esc(value) + "\" maxlength=\"" + max + "\""
                + (required ? " required" : "") + " placeholder=\"" + M3.esc(placeholder) + "\" autocomplete=\"off\" spellcheck=\"false\""
                + (attrs == null || attrs.isEmpty() ? "" : " " + attrs) + ">", hint == null || hint.isEmpty() ? "" : "<span>" + M3.esc(hint) + "</span>");
    }

    /** A text area that grows with its text and shows a live "n / max" counter (needs a unique {@code id}). */
    public static String textarea(String id, String name, String label, String value, int min, int max, boolean required, String placeholder, String hint) {
        return field(label, "<textarea id=\"" + M3.esc(id) + "\" name=\"" + M3.esc(name) + "\" maxlength=\"" + max + "\" minlength=\"" + min + "\"" + (required ? " required" : "")
                        + " rows=\"5\" data-pk-autosize data-pk-count=\"" + max + "\" data-pk-count-for=\"#" + M3.esc(id) + "-n\" placeholder=\"" + M3.esc(placeholder) + "\">"
                        + M3.esc(value) + "</textarea>",
                (hint == null || hint.isEmpty() ? "<span></span>" : "<span>" + M3.esc(hint) + "</span>") + "<span class=\"pk-count\" id=\"" + M3.esc(id) + "-n\">0 / " + max + "</span>");
    }

    /** Big selectable tiles (radio group): icon, title, hint. {@code selected} may be empty. */
    public static String tiles(String name, String legend, List<Option> options, String selected, boolean required) {
        StringBuilder b = new StringBuilder("<fieldset class=\"pk-fieldset\"><legend class=\"pk-choice-legend\">").append(M3.esc(legend)).append("</legend><div class=\"pk-tiles\">");
        for (Option o : options) {
            b.append("<label class=\"pk-tile\"><input type=\"radio\" name=\"").append(M3.esc(name)).append("\" value=\"").append(M3.esc(o.value())).append("\"")
                    .append(o.value().equals(selected) ? " checked" : "").append(required ? " required" : "").append(">")
                    .append("<span class=\"pk-tile-face\"><span class=\"pk-tile-icon\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">").append(M3.esc(o.icon()))
                    .append("</span></span><span class=\"pk-tile-text\"><b>").append(M3.esc(o.title())).append("</b>")
                    .append(o.hint() == null || o.hint().isEmpty() ? "" : "<small>" + M3.esc(o.hint()) + "</small>")
                    .append("</span></span><span class=\"pk-tile-tick\" aria-hidden=\"true\"><span class=\"material-symbols-rounded\">check</span></span></label>");
        }
        return b.append("</div></fieldset>").toString();
    }

    /** Compact selectable pills (radio group) with an icon each. */
    public static String choices(String name, String legend, List<Option> options, String selected, boolean required) {
        StringBuilder b = new StringBuilder("<fieldset class=\"pk-fieldset\"><legend class=\"pk-choice-legend\">").append(M3.esc(legend)).append("</legend><div class=\"pk-choices\">");
        for (Option o : options) {
            b.append("<label class=\"pk-choice\"><input type=\"radio\" name=\"").append(M3.esc(name)).append("\" value=\"").append(M3.esc(o.value())).append("\"")
                    .append(o.value().equals(selected) ? " checked" : "").append(required ? " required" : "").append(">")
                    .append("<span class=\"pk-choice-face\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">").append(M3.esc(o.icon())).append("</span>")
                    .append(M3.esc(o.title())).append("</span></label>");
        }
        return b.append("</div></fieldset>").toString();
    }

    /** The primary action. {@code busyLabel} replaces the label while the form is being sent. */
    public static String button(String icon, String label, String busyLabel) {
        return "<button type=\"submit\" class=\"pk-btn\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">" + M3.esc(icon)
                + "</span><span class=\"pk-btn-label\" data-busy=\"" + M3.esc(busyLabel) + "\">" + M3.esc(label) + "</span></button>";
    }

    /** The invisible field automated senders fill in; refused by the server. */
    public static String honeypot(String name) {
        return "<label aria-hidden=\"true\" style=\"position:absolute;left:-10000px;width:1px;height:1px;overflow:hidden\">Website <input name=\""
                + M3.esc(name) + "\" tabindex=\"-1\" autocomplete=\"off\"></label>";
    }

    // ------------------------------------------------------------------ content parts

    /** A vertical (or, with {@code row}, horizontal) timeline of steps. */
    public static String timeline(List<Step> steps, boolean row) {
        StringBuilder b = new StringBuilder("<ol class=\"pk-tl").append(row ? " is-row" : "").append("\">");
        for (Step s : steps) {
            String state = s.state() == State.DONE ? "is-done" : s.state() == State.NOW ? "is-now" : "is-next";
            b.append("<li class=\"").append(state).append("\"").append(s.state() == State.NOW ? " aria-current=\"step\"" : "")
                    .append("><span class=\"pk-tl-dot\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">")
                    .append(s.state() == State.DONE ? "check" : M3.esc(s.icon())).append("</span></span><div><div class=\"pk-tl-title\">").append(M3.esc(s.title())).append("</div>")
                    .append(s.text() == null || s.text().isEmpty() ? "" : "<div class=\"pk-tl-text\">" + M3.esc(s.text()) + "</div>").append("</div></li>");
        }
        return b.append("</ol>").toString();
    }

    /**
     * A stepper skeleton (for example You -> Rules -> Send): the labels with the active one highlighted. Put the panes next to it as
     * {@code <div class="pk-pane" data-pk-pane="0">}; {@code [data-pk-next]} / {@code [data-pk-prev]} buttons move between them.
     * Without script the page simply shows all panes and the stepper is hidden by the page's own CSS ({@code .pk-stepper-wrap}).
     */
    public static String stepper(List<String> labels, int active) {
        StringBuilder b = new StringBuilder("<div class=\"pk-stepper-wrap\" data-pk-stepper=\"" + active + "\"><ol class=\"pk-stepper\">");
        for (int i = 0; i < labels.size(); i++) {
            String state = i < active ? "is-done" : i == active ? "is-now" : "is-next";
            b.append("<li class=\"").append(state).append("\"").append(i == active ? " aria-current=\"step\"" : "").append("><span class=\"pk-step-dot\">")
                    .append(i < active ? "<span class=\"material-symbols-rounded\">check</span>" : String.valueOf(i + 1)).append("</span><span>")
                    .append(M3.esc(labels.get(i))).append("</span></li>");
        }
        return b.append("</ol></div>").toString();
    }

    /** A tips box: lightbulb, a bold title and a short list. */
    public static String help(String icon, String title, List<String> items) {
        StringBuilder b = new StringBuilder("<div class=\"pk-help\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">").append(M3.esc(icon)).append("</span><div><b>")
                .append(M3.esc(title)).append("</b><ul>");
        for (String item : items) {
            b.append("<li>").append(M3.esc(item)).append("</li>");
        }
        return b.append("</ul></div></div>").toString();
    }

    /** An inline notice; an error is announced to screen readers. */
    public static String notice(Tone tone, String text) {
        String icon = switch (tone) {
            case OK -> "task_alt";
            case ERROR -> "error";
            case WARN -> "warning";
            default -> "info";
        };
        return "<div class=\"pk-notice\" data-tone=\"" + tone.key + "\" role=\"" + (tone == Tone.ERROR ? "alert" : "status") + "\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">"
                + icon + "</span><span>" + M3.esc(text) + "</span></div>";
    }

    /** A plain card with a title and an icon; {@code bodyHtml} is the content. */
    public static String card(String icon, String title, String bodyHtml) {
        return "<div class=\"pk-card\"><h2><span class=\"material-symbols-rounded\" aria-hidden=\"true\">" + M3.esc(icon) + "</span>" + M3.esc(title) + "</h2>" + bodyHtml + "</div>";
    }

    /**
     * The "it worked" state: a morphing badge with an animated check, headline, lead, chips (ticket number, who it was filed as) and
     * a body (usually a {@link #timeline} of what happens next).
     */
    public static String success(String title, String lead, String chipsHtml, String bodyHtml) {
        return "<section class=\"pk-success pk-rise\" style=\"--i:0\"><div class=\"pk-hero-art\" aria-hidden=\"true\">"
                + M3.shapeSvg(2, 360, "var(--pk-art-1)", "right:-110px;top:-150px") + M3.shapeSvg(1, 240, "var(--pk-art-2)", "left:-90px;bottom:-120px") + "</div>"
                + "<div class=\"pk-check\"><div class=\"pk-badge\" data-pk-morph=\"0,3,1\" style=\"--s:132px\"><svg viewBox=\"0 0 100 100\" aria-hidden=\"true\"><use href=\"#m3s0\"></use></svg></div>"
                + "<svg class=\"pk-check-mark\" viewBox=\"0 0 100 100\" aria-hidden=\"true\"><path d=\"M31 52 L45 66 L71 36\"></path></svg></div>"
                + "<h1>" + M3.esc(title) + "</h1>" + (lead == null || lead.isEmpty() ? "" : "<p>" + M3.esc(lead) + "</p>")
                + (chipsHtml == null || chipsHtml.isEmpty() ? "" : "<div class=\"pk-eyebrow\" style=\"justify-content:center\">" + chipsHtml + "</div>")
                + (bodyHtml == null ? "" : bodyHtml) + "</section>";
    }

    /** The ticket number pill with a copy button ({@code number} is plain text such as "#1a2b3c4d"). */
    public static String ticket(String caption, String number) {
        return "<div class=\"pk-ticket\"><div><small>" + M3.esc(caption) + "</small><div>" + M3.esc(number) + "</div></div>"
                + "<button type=\"button\" class=\"pk-icon-btn\" data-pk-copy=\"" + M3.esc(number) + "\" aria-label=\"Copy the number\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">content_copy</span></button></div>";
    }
    // ------------------------------------------------------------------ parts of the gate, the appeal and the status pages

    /** Like {@link #section} but with an icon on the spine instead of a number (for steps of a wizard). */
    public static String panel(String icon, String title, String hint, String bodyHtml) {
        return "<section class=\"pk-sec pk-panel\"><span class=\"pk-num\" aria-hidden=\"true\"><span class=\"material-symbols-rounded\">" + M3.esc(icon) + "</span></span>"
                + "<div><h2>" + M3.esc(title) + "</h2>" + (hint == null || hint.isEmpty() ? "" : "<p class=\"pk-sec-hint\">" + M3.esc(hint) + "</p>")
                + "</div><div class=\"pk-sec-body\">" + bodyHtml + "</div></section>";
    }

    /**
     * A friendly banner: icon on a tonal square, a bold title and a sentence. Softer than a notice; for things a visitor should know
     * but not worry about (a cooldown, a planned restart). {@code extraHtml} (trusted markup, may be empty) goes under the sentence.
     */
    public static String banner(Tone tone, String icon, String title, String text, String extraHtml) {
        return "<div class=\"pk-banner\" data-tone=\"" + tone.key + "\" role=\"status\"><span class=\"pk-banner-icon\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">"
                + M3.esc(icon) + "</span></span><div><b>" + M3.esc(title) + "</b>" + (text == null || text.isEmpty() ? "" : "<p>" + M3.esc(text) + "</p>")
                + (extraHtml == null ? "" : extraHtml) + "</div></div>";
    }

    /**
     * An expandable card (a native {@code <details>}, so it also works without script). kit.js marks it {@code is-read} the first
     * time it is opened and sends {@code pk:read} so a page can count them. {@code meta} is a short right-aligned note.
     */
    public static String fold(String icon, String title, String meta, String bodyHtml, boolean open) {
        return "<details class=\"pk-fold\" data-pk-fold" + (open ? " open" : "") + "><summary><span class=\"pk-fold-icon\"><span class=\"material-symbols-rounded pk-fold-glyph\" aria-hidden=\"true\">"
                + M3.esc(icon) + "</span><span class=\"material-symbols-rounded pk-fold-done\" aria-hidden=\"true\">check</span></span><span class=\"pk-fold-title\">" + M3.esc(title) + "</span>"
                + (meta == null || meta.isEmpty() ? "" : "<span class=\"pk-fold-meta\">" + M3.esc(meta) + "</span>")
                + "<span class=\"material-symbols-rounded pk-fold-arrow\" aria-hidden=\"true\">expand_more</span></summary><div class=\"pk-fold-body\">" + bodyHtml + "</div></details>";
    }

    /** A big switch row (a checkbox with {@code role="switch"}; posts {@code name=1} when on). {@code attrs} is trusted markup for the input. */
    public static String switchRow(String name, String title, String hint, boolean checked, boolean required, String attrs) {
        return "<label class=\"pk-switch-row\"><span class=\"pk-switch-text\"><b>" + M3.esc(title) + "</b>"
                + (hint == null || hint.isEmpty() ? "" : "<small>" + M3.esc(hint) + "</small>") + "</span>"
                + "<input type=\"checkbox\" role=\"switch\" class=\"pk-switch-input\" name=\"" + M3.esc(name) + "\" value=\"1\"" + (checked ? " checked" : "") + (required ? " required" : "")
                + (attrs == null || attrs.isEmpty() ? "" : " " + attrs) + "><span class=\"pk-switch\" aria-hidden=\"true\"><span class=\"pk-switch-thumb\"><span class=\"material-symbols-rounded\">check</span></span></span></label>";
    }

    /** A thin progress bar with a caption ({@code percent} 0-100). Scripts update it by setting {@code --v} and the caption. */
    public static String progress(int percent, String caption, String attrs) {
        int v = Math.max(0, Math.min(100, percent));
        return "<div class=\"pk-progress\" role=\"progressbar\" aria-valuemin=\"0\" aria-valuemax=\"100\" aria-valuenow=\"" + v + "\" aria-label=\"" + M3.esc(caption) + "\" style=\"--v:" + v + "\""
                + (attrs == null || attrs.isEmpty() ? "" : " " + attrs) + "><span class=\"pk-progress-cap\">" + M3.esc(caption) + "</span><span class=\"pk-progress-track\"><span class=\"pk-progress-fill\"></span></span></div>";
    }

    /**
     * A statistic tile: icon, small label, one big value and a line of context. {@code meter} 0-100 draws a thin bar under the value,
     * a negative number draws none. A value with a number in it counts up when it appears ({@code data-pk-countup}).
     */
    public static String stat(String icon, String label, String value, String sub, Tone tone, int meter) {
        return "<div class=\"pk-stat\" data-tone=\"" + tone.key + "\"><span class=\"pk-stat-icon\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">" + M3.esc(icon)
                + "</span></span><div class=\"pk-stat-body\"><small>" + M3.esc(label) + "</small><b data-pk-countup>" + M3.esc(value) + "</b>"
                + (sub == null || sub.isEmpty() ? "" : "<span class=\"pk-stat-sub\">" + M3.esc(sub) + "</span>")
                + (meter < 0 ? "" : "<span class=\"pk-meter\" style=\"--v:" + Math.min(100, meter) + "\"><span></span></span>") + "</div></div>";
    }

    /**
     * A Minecraft name field with a live face: the player's head on the left, the name field on the right and a status line under
     * it ("Found the skin of Steve"). kit.js asks {@code headUrl + "?name=..."} (a JSON endpoint of the page, see
     * {@code dash.community.PublicHeads#serveAnonymous}) while the visitor types. Names that cannot be Minecraft names are
     * never looked up. {@code idle} is the hint before anything is typed, {@code miss} the sentence when no skin exists
     * ("{0}" is the name).
     */
    public static String nameCheck(String inputName, String label, String value, String headUrl, boolean required, String placeholder, String idle, String miss, int headSize) {
        return "<div class=\"pk-namecheck\" data-pk-namecheck data-state=\"idle\" data-pk-head-endpoint=\"" + M3.esc(headUrl) + "\" data-miss=\"" + M3.esc(miss) + "\" data-idle=\"" + M3.esc(idle) + "\">"
                + head(headSize, "", "data-pk-namecheck-head") + "<div class=\"pk-namecheck-body\">"
                + "<label class=\"pk-field\"><span>" + M3.esc(label) + "</span><input name=\"" + M3.esc(inputName) + "\" value=\"" + M3.esc(value) + "\" maxlength=\"16\""
                + (required ? " required" : "") + " pattern=\"[A-Za-z0-9_]{3,16}\" title=\"Names have 3 to 16 letters, digits or underscores.\" placeholder=\"" + M3.esc(placeholder)
                + "\" autocomplete=\"off\" autocapitalize=\"off\" spellcheck=\"false\" data-pk-name-input></label>"
                + "<div class=\"pk-namecheck-status\" aria-live=\"polite\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">info</span><span data-pk-namecheck-text>" + M3.esc(idle) + "</span></div>"
                + "</div></div>";
    }

    /** A large link tile for a hub page: icon, title, one sentence, an arrow. {@code extraHtml} (trusted, may be empty) goes under the sentence. */
    public static String hubTile(String icon, String title, String text, String href, Tone tone, String extraHtml) {
        return "<a class=\"pk-hub\" data-tone=\"" + tone.key + "\" href=\"" + M3.esc(href) + "\"><span class=\"pk-hub-icon\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">"
                + M3.esc(icon) + "</span></span><span class=\"pk-hub-text\"><b>" + M3.esc(title) + "</b><span>" + M3.esc(text) + "</span>" + (extraHtml == null ? "" : extraHtml)
                + "</span><span class=\"material-symbols-rounded pk-hub-arrow\" aria-hidden=\"true\">arrow_forward</span></a>";
    }

    /** A decoration made of square blocks: one string per row, {@code #} strong block, {@code o} soft block, {@code .} faint block, {@code *} bright block, space empty. */
    public static String blocks(String[] rows, int cell, String cssClass) {
        int width = 0;
        for (String row : rows) {
            width = Math.max(width, row.length());
        }
        StringBuilder b = new StringBuilder("<svg class=\"pk-blocks " + M3.esc(cssClass) + "\" viewBox=\"0 0 " + width * cell + " " + rows.length * cell + "\" aria-hidden=\"true\" focusable=\"false\">");
        int n = 0;
        for (int y = 0; y < rows.length; y++) {
            for (int x = 0; x < rows[y].length(); x++) {
                char c = rows[y].charAt(x);
                String kind = switch (c) {
                    case '#' -> "b1";
                    case 'o' -> "b2";
                    case '.' -> "b3";
                    case '*' -> "b4";
                    default -> "";
                };
                if (!kind.isEmpty()) {
                    b.append("<rect class=\"").append(kind).append("\" style=\"--n:").append(n++ % 7).append("\" x=\"").append(x * cell + 1).append("\" y=\"").append(y * cell + 1)
                            .append("\" width=\"").append(cell - 2).append("\" height=\"").append(cell - 2).append("\" rx=\"").append(Math.max(2, cell / 6)).append("\"/>");
                }
            }
        }
        return b.append("</svg>").toString();
    }

    // ------------------------------------------------------------------ times and numbers in a sentence

    private static final DateTimeFormatter UTC_STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'", Locale.ROOT).withZone(ZoneOffset.UTC);

    /** A moment as {@code 2026-12-20 04:00 UTC}. */
    public static String stampUtc(long millis) {
        return UTC_STAMP.format(Instant.ofEpochMilli(millis));
    }

    /**
     * A span of time as a friendly sentence part: "12 days and 4 hours", "3 hours and 20 minutes", "45 minutes", "less than a minute".
     * Rounded up to the minute and never more than two units. kit.js produces the same text in the visitor's language.
     */
    public static String duration(long millis) {
        long minutes = millis <= 0 ? 0 : (millis + 59_999L) / 60_000L;
        long days = minutes / 1440;
        long hours = minutes % 1440 / 60;
        long mins = minutes % 60;
        if (days > 0) {
            return unit(days, "day") + (hours > 0 ? " and " + unit(hours, "hour") : "");
        }
        if (hours > 0) {
            return unit(hours, "hour") + (mins > 0 ? " and " + unit(mins, "minute") : "");
        }
        return mins > 0 ? unit(mins, "minute") : "less than a minute";
    }

    private static String unit(long n, String name) {
        return n + " " + name + (n == 1 ? "" : "s");
    }

    /**
     * A sentence with the time left until {@code epochMillis} in it: {@code pattern} holds {@code {0}} ("A new appeal is possible in {0}."),
     * kit.js keeps the span up to date every half minute and translates the pattern first.
     */
    public static String until(long epochMillis, long nowMillis, String pattern) {
        return "<span class=\"pk-until\" data-pk-until=\"" + epochMillis + "\" data-pk-fmt=\"" + M3.esc(pattern) + "\">"
                + M3.esc(pattern.replace("{0}", duration(epochMillis - nowMillis))) + "</span>";
    }

    /**
     * A number inside a translatable sentence ("If an appeal is rejected, you can send a new one after {0} days."): the English text for
     * browsers without script, the parts kit.js needs to translate the pattern first and then put the number in.
     */
    public static String fmt(String pattern, long n) {
        return "<span data-pk-fmt=\"" + M3.esc(pattern) + "\" data-pk-n=\"" + n + "\">" + M3.esc(pattern.replace("{0}", Long.toString(n))) + "</span>";
    }
}
