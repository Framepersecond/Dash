package dash.ops;

import dash.web.M3;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Building blocks of the operations pages (restarts, tasks, maintenance mode, offsite backups, restore preview, lag
 * detective, plugin updates, notifications, the backups card). The look lives in real files below {@code web/adm/}
 * ({@code ops.css}, {@code ops.js} and one pair per page); this class reads them once and wraps a page body. Every method
 * takes text that is already escaped where it says "html" and plain text everywhere else. Platform free.
 */
public final class OpsUi {
    private static final Map<String, String> FILES = new ConcurrentHashMap<>();

    private OpsUi() {
    }

    // ------------------------------------------------------------------ assets

    /** A resource below {@code web/adm/} as text with LF endings; empty when it does not exist. */
    public static String asset(String name) {
        return FILES.computeIfAbsent(name, n -> {
            try (InputStream in = OpsUi.class.getClassLoader().getResourceAsStream("web/adm/" + n)) {
                return in == null ? "" : new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
            } catch (IOException ex) {
                return "";
            }
        });
    }

    /**
     * The page: shared and page style, the body inside {@code .ops}, shared and page script. {@code key} names the
     * {@code ops-<key>.css/js} pair ({@code null} for none); {@code now} lets the countdowns follow the server clock.
     */
    public static String page(String key, long now, String body) {
        String css = asset("ops.css") + (key == null ? "" : asset("ops-" + key + ".css"));
        String js = asset("ops.js") + (key == null ? "" : asset("ops-" + key + ".js"));
        return "<style data-ops>" + css + "</style><div class=\"ops\" data-now=\"" + now + "\"" + (key == null ? "" : " data-page=\"" + key + "\"") + ">"
                + body + "</div><script>" + js + "</script>";
    }

    // ------------------------------------------------------------------ hero

    /**
     * The header band of a page. {@code tone}: primary | secondary | tertiary | ok | warn | err | neutral. {@code shape}: the M3
     * morph shape drawn behind it (0-29). Every html argument may be null.
     */
    public static String hero(String tone, int shape, String chipsHtml, String icon, String kicker, String titleHtml, String subHtml,
            String factsHtml, String actionsHtml) {
        return hero(tone, shape, chipsHtml, icon, kicker, titleHtml, subHtml, factsHtml, actionsHtml, null);
    }

    /** As above with {@code asideHtml}: a block (a ring, a gauge) shown at the right of the headline. */
    public static String hero(String tone, int shape, String chipsHtml, String icon, String kicker, String titleHtml, String subHtml,
            String factsHtml, String actionsHtml, String asideHtml) {
        StringBuilder b = new StringBuilder("<section class=\"ops-hero t-").append(tone).append("\">");
        b.append(M3.shapeSvg(shape, 300, "var(--h-acc)", "").replace("<svg ", "<svg class=\"ops-shape\" aria-hidden=\"true\" "));
        b.append(M3.shapeSvg((shape + 7) % 30, 260, "var(--h-acc)", "").replace("<svg ", "<svg class=\"ops-shape s2\" aria-hidden=\"true\" "));
        if (chipsHtml != null && !chipsHtml.isEmpty()) {
            b.append("<div class=\"ops-hero-top\">").append(chipsHtml).append("</div>");
        }
        if (asideHtml != null) {
            b.append("<div class=\"ops-hero-split\"><div class=\"ops-hero-text\">");
        }
        b.append("<div role=\"status\">");
        if (kicker != null && !kicker.isEmpty()) {
            b.append("<div class=\"ops-hero-kicker\">").append(M3.esc(kicker)).append("</div>");
        }
        b.append("<div class=\"ops-hero-line\">");
        if (icon != null && !icon.isEmpty()) {
            b.append("<span class=\"material-symbols-rounded\" aria-hidden=\"true\">").append(icon).append("</span>");
        }
        b.append("<h1 class=\"ops-big\">").append(titleHtml).append("</h1></div></div>");
        if (subHtml != null && !subHtml.isEmpty()) {
            b.append("<p class=\"ops-hero-sub\">").append(subHtml).append("</p>");
        }
        if (asideHtml != null) {
            b.append("</div>").append(asideHtml).append("</div>");
        }
        if (factsHtml != null && !factsHtml.isEmpty()) {
            b.append("<div class=\"ops-hero-facts\">").append(factsHtml).append("</div>");
        }
        if (actionsHtml != null && !actionsHtml.isEmpty()) {
            b.append("<div class=\"ops-hero-actions\">").append(actionsHtml).append("</div>");
        }
        return b.append("</section>").toString();
    }

    /** Hero art: a row of round nodes joined by a line; each node is {icon, state} with state done | active | fail | warn | off. */
    public static String artNodes(String[][] nodes) {
        StringBuilder b = new StringBuilder("<div class=\"ops-art-nodes\" aria-hidden=\"true\">");
        for (String[] n : nodes) {
            b.append("<span class=\"n ").append(n[1]).append("\"><span class=\"material-symbols-rounded\">").append(n[0]).append("</span></span>");
        }
        return b.append("</div>").toString();
    }

    /** Hero art: one big round badge with an icon, a value and a caption. */
    public static String artBadge(String icon, String valueHtml, String caption) {
        return "<div class=\"ops-art-badge\" aria-hidden=\"true\"><span class=\"material-symbols-rounded\">" + icon + "</span><b>" + valueHtml + "</b><small>" + M3.esc(caption) + "</small></div>";
    }

    /** A chip inside the hero ({@code text} is plain text). */
    public static String hchip(String icon, String text) {
        return "<span class=\"ops-hchip\">" + (icon == null ? "" : "<span class=\"material-symbols-rounded\" aria-hidden=\"true\">" + icon + "</span>") + M3.esc(text) + "</span>";
    }

    /** A monospace outlined chip inside the hero (paths, zone names). */
    public static String hline(String text) {
        return "<span class=\"ops-hchip line\" title=\"" + M3.esc(text) + "\">" + M3.esc(text) + "</span>";
    }

    /** A labelled number of the hero; {@code valueHtml} is html. */
    public static String fact(String label, String valueHtml) {
        return "<div class=\"ops-fact\"><b>" + M3.esc(label) + "</b><span>" + valueHtml + "</span></div>";
    }

    // ------------------------------------------------------------------ cards and parts

    /** A card with an icon header. {@code extraHtml} sits at the right of the header (chips, buttons); {@code body} is html. */
    public static String card(String icon, String title, String extraHtml, String body) {
        return card(null, icon, title, null, extraHtml, body);
    }

    /** As {@link #card(String, String, String, String)} with a tone ({@code warn | err | ok | null}), an optional small line under the title and an id. */
    public static String card(String tone, String icon, String title, String small, String extraHtml, String body) {
        return "<section class=\"ops-card" + (tone == null ? "" : " t-" + tone) + "\"><div class=\"ops-card-h\"><span class=\"ops-ico\" aria-hidden=\"true\"><span class=\"material-symbols-rounded\">"
                + icon + "</span></span><h2>" + M3.esc(title) + (small == null ? "" : "<small>" + small + "</small>") + "</h2>" + (extraHtml == null ? "" : extraHtml)
                + "</div>" + body + "</section>";
    }

    /** One big number tile; {@code tone}: primary | secondary | tertiary | ok | warn | err | null. */
    public static String stat(String label, String valueHtml, String small, String tone) {
        return "<div class=\"ops-stat" + (tone == null ? "" : " t-" + tone) + "\"><b>" + M3.esc(label) + "</b><span>" + valueHtml + "</span>"
                + (small == null || small.isEmpty() ? "" : "<small>" + small + "</small>") + "</div>";
    }

    public static String stats(String... tiles) {
        return "<div class=\"ops-stats\">" + String.join("", tiles) + "</div>";
    }

    /** A note box: {@code tone}: ok | warn | err | plain | null (tonal). {@code html} is html. */
    public static String callout(String tone, String icon, String html) {
        return "<div class=\"ops-callout" + (tone == null ? "" : " " + tone) + "\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">" + icon + "</span><div>" + html + "</div></div>";
    }

    /** The page's message banner (the {@code ?m=} / {@code ?t=} answer of an action). */
    public static String flash(String text, boolean error) {
        return text == null || text.isBlank() ? "" : M3.banner(error ? "error" : "check_circle", M3.esc(text), error ? "err" : "ok");
    }

    /** An empty state: a morphing shape with an icon, one sentence and, optionally, one action ({@code actionHtml}). */
    public static String empty(String icon, String title, String body, String actionHtml) {
        return "<div class=\"ops-empty\"><div class=\"art\">" + M3.shapeSvg(Math.floorMod(icon.hashCode(), 30), 96, "var(--pc)", null) + "<span class=\"material-symbols-rounded\" style=\"color:var(--opc)\" aria-hidden=\"true\">"
                + icon + "</span></div><h3>" + M3.esc(title) + "</h3>" + (body == null || body.isEmpty() ? "" : "<p>" + M3.esc(body) + "</p>")
                + (actionHtml == null ? "" : "<div>" + actionHtml + "</div>") + "</div>";
    }

    /** A list row: icon, title, small line, trailing html. {@code title}/{@code sub}/{@code trailing} are html. */
    public static String li(String icon, String titleHtml, String subHtml, String trailingHtml) {
        return "<div class=\"ops-li\">" + (icon == null ? "" : "<span class=\"material-symbols-rounded\" aria-hidden=\"true\">" + icon + "</span>")
                + "<div class=\"ops-li-b\"><div class=\"ops-li-t\">" + titleHtml + "</div>" + (subHtml == null || subHtml.isEmpty() ? "" : "<div class=\"ops-li-s\">" + subHtml + "</div>")
                + "</div>" + (trailingHtml == null ? "" : "<div class=\"ops-li-x\">" + trailingHtml + "</div>") + "</div>";
    }

    public static String list(String... rows) {
        return "<div class=\"ops-list\">" + String.join("", rows) + "</div>";
    }

    /** A progress bar; {@code percent} 0-100, {@code tone}: ok | warn | err | null. */
    public static String bar(double percent, String tone, boolean big) {
        return "<div class=\"ops-bar" + (tone == null ? "" : " " + tone) + (big ? " big" : "") + "\" role=\"presentation\"><i style=\"--w:" + Math.max(0, Math.min(100, Math.round(percent))) + "%\"></i></div>";
    }

    // ------------------------------------------------------------------ steps

    /** One step of a stepper; {@code state}: done | active | fail | warn | skip | todo. {@code icon} null picks one by state. */
    public record Step(String state, String icon, String titleHtml, String detailHtml, String extraHtml) {
        public static Step of(String state, String titleHtml, String detailHtml) {
            return new Step(state, null, titleHtml, detailHtml, null);
        }

        public Step with(String extra) {
            return new Step(state, icon, titleHtml, detailHtml, extra);
        }

        public Step icon(String name) {
            return new Step(state, name, titleHtml, detailHtml, extraHtml);
        }
    }

    public static String steps(List<Step> steps, boolean horizontal) {
        StringBuilder b = new StringBuilder("<ol class=\"ops-steps").append(horizontal ? " h" : "").append("\">");
        int n = 0;
        for (Step s : steps) {
            n++;
            String icon = s.icon() != null ? s.icon() : switch (s.state()) {
                case "done" -> "check";
                case "fail" -> "close";
                case "warn" -> "priority_high";
                case "active" -> "more_horiz";
                case "skip" -> "remove";
                default -> "";
            };
            b.append("<li class=\"ops-step s-").append(s.state()).append("\"><span class=\"ops-dot\" aria-hidden=\"true\">")
                    .append(icon.isEmpty() ? "<b style=\"font-size:14px\">" + n + "</b>" : "<span class=\"material-symbols-rounded\">" + icon + "</span>")
                    .append("</span><div><div class=\"ops-step-t\">").append(s.titleHtml()).append("</div>")
                    .append(s.detailHtml() == null || s.detailHtml().isEmpty() ? "" : "<div class=\"ops-step-d\">" + s.detailHtml() + "</div>")
                    .append(s.extraHtml() == null ? "" : "<div class=\"ops-step-x\">" + s.extraHtml() + "</div>").append("</div></li>");
        }
        return b.append("</ol>").toString();
    }

    // ------------------------------------------------------------------ tabs and accordions

    /** The tab buttons; the caller writes the panels with {@link #panel}. {@code items}: key, icon, label. */
    public static String tabs(String id, String[][] items, String activeKey, boolean remember) {
        StringBuilder b = new StringBuilder("<div class=\"ops-tabs\" role=\"tablist\" data-ops-tabs=\"").append(id).append('"').append(remember ? " data-remember" : "").append('>');
        for (String[] it : items) {
            boolean on = it[0].equals(activeKey);
            b.append("<button type=\"button\" class=\"ops-tab\" role=\"tab\" data-tab=\"").append(it[0]).append("\" aria-selected=\"").append(on).append("\">")
                    .append(it[1] == null ? "" : "<span class=\"material-symbols-rounded\" aria-hidden=\"true\">" + it[1] + "</span>").append(M3.esc(it[2])).append("</button>");
        }
        return b.append("</div>").toString();
    }

    public static String panel(String id, String key, boolean active, String body) {
        return "<div class=\"ops-panel\" role=\"tabpanel\" data-ops-panel=\"" + id + "\" data-tab=\"" + key + "\"" + (active ? "" : " hidden") + ">" + body + "</div>";
    }

    /** A collapsible group of settings. {@code smallHtml} is html. */
    public static String details(String icon, String title, String smallHtml, boolean open, String body) {
        return "<details class=\"ops-acc\"" + (open ? " open" : "") + "><summary><span class=\"material-symbols-rounded\" aria-hidden=\"true\">" + icon + "</span><span class=\"ops-acc-t\">"
                + M3.esc(title) + (smallHtml == null || smallHtml.isEmpty() ? "" : "<small>" + smallHtml + "</small>")
                + "</span><span class=\"material-symbols-rounded chev\" aria-hidden=\"true\">expand_more</span></summary><div class=\"ops-acc-b\">" + body + "</div></details>";
    }

    // ------------------------------------------------------------------ forms

    public static String field(String label, String control) {
        return M3.field(label, control, "var(--scl)");
    }

    /** A labelled check box that posts {@code name=1}. {@code smallHtml} is html. */
    public static String check(String name, boolean on, boolean disabled, String label, String smallHtml) {
        return "<label class=\"ops-check\"><input type=\"checkbox\" name=\"" + name + "\" value=\"1\"" + (on ? " checked" : "") + (disabled ? " disabled" : "") + "><span>" + M3.esc(label)
                + (smallHtml == null || smallHtml.isEmpty() ? "" : "<small>" + smallHtml + "</small>") + "</span></label>";
    }

    /** A form that posts to a module route; {@code inner} is html. */
    public static String post(String action, String inner) {
        return "<form action=\"" + action + "\" method=\"post\" class=\"ops-inline\">" + inner + "</form>";
    }

    // ------------------------------------------------------------------ small formatting helpers

    /** "2 h 5 min" style age of a past moment. */
    public static String ago(long thenMillis, long nowMillis) {
        if (thenMillis <= 0) {
            return "never";
        }
        long s = Math.max(0, (nowMillis - thenMillis) / 1000);
        if (s < 60) {
            return "just now";
        }
        long m = s / 60;
        if (m < 60) {
            return m + " min ago";
        }
        long h = m / 60;
        if (h < 48) {
            return h + " h ago";
        }
        return h / 24 + " days ago";
    }

    /** "in 3 h 5 min" style distance to a future moment. */
    public static String in(long thenMillis, long nowMillis) {
        long s = Math.max(0, (thenMillis - nowMillis) / 1000);
        if (s < 60) {
            return "in " + s + " s";
        }
        long m = s / 60;
        if (m < 60) {
            return "in " + m + " min";
        }
        long h = m / 60;
        if (h < 48) {
            return "in " + h + " h " + (m % 60) + " min";
        }
        return "in " + h / 24 + " days";
    }

    public static String bytes(long size) {
        if (size < 1024) {
            return size + " B";
        }
        double v = size / 1024d;
        String[] units = {"KB", "MB", "GB", "TB"};
        int i = 0;
        while (v >= 1024 && i < units.length - 1) {
            v /= 1024d;
            i++;
        }
        return String.format(java.util.Locale.ROOT, v >= 100 ? "%.0f %s" : "%.1f %s", v, units[i]);
    }

    /** A live countdown element; {@code fmt}: words | clock. */
    public static String count(long atMillis, String fmt, String doneText) {
        return "<span class=\"ops-time\" data-ops-count=\"" + atMillis + "\" data-fmt=\"" + fmt + "\"" + (doneText == null ? "" : " data-done=\"" + M3.esc(doneText) + "\"") + "></span>";
    }
}
