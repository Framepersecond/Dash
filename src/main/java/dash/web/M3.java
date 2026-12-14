package dash.web;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Shared building blocks for the Material 3 Expressive pages. Values (shapes, palettes, radii) mirror the
 * "Dash M3 Expressive v2" design. This file is identical in Dash, ForgeDash and FabricDash.
 */
public final class M3 {

    /** Design SHAPES: lobe count and lobe depth of the organic avatar/icon shapes. */
    private static final double[][] SHAPES = {{9, .075}, {4, .17}, {12, .045}, {6, .1}, {8, .06}};
    /** Design AV palette: container/on-container pairs used for avatars, in design order. */
    public static final String[][] AV = {
            {"var(--pc)", "var(--opc)"}, {"var(--tc)", "var(--otc)"}, {"var(--sc2)", "var(--osc2)"},
            {"var(--okc)", "var(--onokc)"}, {"var(--warnc)", "var(--onwarnc)"}};
    /** Design TC palette for tool tiles. */
    public static final String[][] TC = {{"var(--pc)", "var(--opc)"}, {"var(--tc)", "var(--otc)"}, {"var(--sc2)", "var(--osc2)"}};
    public static final String EXP = "cubic-bezier(.38,1.21,.22,1)";

    private static final Map<String, String> CACHE = new ConcurrentHashMap<>();

    private M3() {
    }

    /** Organic "cookie" outline: r = R * (1 + depth * cos(n * a)), 200 segments, like the design's polar(). */
    public static String polar(double n, double depth, int size) {
        String key = n + "|" + depth + "|" + size;
        String cached = CACHE.get(key);
        if (cached != null) {
            return cached;
        }
        double c = size / 2.0;
        double radius = c / (1 + depth);
        StringBuilder path = new StringBuilder(4200);
        for (int i = 0; i <= 200; i++) {
            double a = i / 200.0 * Math.PI * 2;
            double r = radius * (1 + depth * Math.cos(n * a));
            path.append(i == 0 ? 'M' : 'L').append(f2(c + r * Math.cos(a))).append(' ').append(f2(c + r * Math.sin(a)));
        }
        String result = path.append('Z').toString();
        CACHE.put(key, result);
        return result;
    }

    /** Design shape(i, size): cycles through SHAPES. */
    public static String shape(int index, int size) {
        double[] s = SHAPES[Math.floorMod(index, SHAPES.length)];
        return polar(s[0], s[1], size);
    }

    /** Variant id of the extra profile shape polar(12, .05) the design uses for the 112px avatar. */
    public static final int SHAPE_PROFILE = 5;

    /**
     * One {@code <symbol>} per design shape, drawn on a 100x100 box. The outline is linear in its size, so
     * scaling the symbol gives exactly the path the design computes per size, while each page ships the
     * 3 KB outlines once instead of once per avatar.
     */
    public static String shapeDefs() {
        StringBuilder defs = new StringBuilder("<svg width=\"0\" height=\"0\" aria-hidden=\"true\" focusable=\"false\" style=\"position:absolute;width:0;height:0;overflow:hidden\"><defs>");
        for (int i = 0; i < SHAPES.length; i++) {
            defs.append("<symbol id=\"m3s").append(i).append("\" viewBox=\"0 0 100 100\"><path d=\"").append(shape(i, 100)).append("\"></path></symbol>");
        }
        defs.append("<symbol id=\"m3s").append(SHAPE_PROFILE).append("\" viewBox=\"0 0 100 100\"><path d=\"").append(polar(12, .05, 100)).append("\"></path></symbol>");
        return defs.append("</defs></svg>").toString();
    }

    /** {@code <svg>} showing shape {@code variant} at {@code size} px filled with {@code fill}. */
    public static String shapeSvg(int variant, int size, String fill, String svgStyle) {
        int v = variant == SHAPE_PROFILE ? SHAPE_PROFILE : Math.floorMod(variant, SHAPES.length);
        return "<svg width=\"" + size + "\" height=\"" + size + "\" viewBox=\"0 0 100 100\" aria-hidden=\"true\" style=\""
                + (svgStyle == null ? "position:absolute;inset:0" : svgStyle) + "\"><use href=\"#m3s" + v + "\" style=\"fill:" + fill + "\"></use></svg>";
    }

    /** An organic shape filled with {@code fill}, with {@code inner} centred on top. */
    public static String shapeBox(int variant, int size, String fill, String inner, String extraSvgStyle) {
        return "<div style=\"position:relative;width:" + size + "px;height:" + size + "px;flex:none\">"
                + shapeSvg(variant, size, fill, "position:absolute;inset:0" + (extraSvgStyle == null ? "" : ";" + extraSvgStyle))
                + inner + "</div>";
    }

    /** Design avatar: organic shape + initial (+ optional online dot whose ring matches {@code dotBorder}). */
    public static String avatar(String name, int index, int size, int fontSize, int weight, String dotBorder) {
        String[] pal = AV[Math.floorMod(index, AV.length)];
        String initial = name == null || name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase(Locale.ROOT);
        String dot = dotBorder == null ? "" : "<span style=\"position:absolute;right:-1px;bottom:-1px;width:12px;height:12px;border-radius:6px;background:var(--ok);border:2px solid " + dotBorder + "\"></span>";
        return shapeBox(index, size, pal[0],
                "<span style=\"position:absolute;inset:0;display:grid;place-items:center;font-weight:" + weight + ";font-size:" + fontSize
                        + "px;color:" + pal[1] + "\">" + esc(initial) + "</span>" + dot, null);
    }

    /** Icon centred on an organic shape (plugin cards, tool cards, logo marks). */
    public static String shapeIcon(int variant, int size, String fill, String iconColor, String icon, int iconSize, boolean filled) {
        return shapeBox(variant, size, fill, "<span class=\"material-symbols-rounded\" style=\"position:absolute;inset:0;display:grid;place-items:center;color:"
                + iconColor + (iconSize > 0 ? ";font-size:" + iconSize + "px" : "") + (filled ? ";font-variation-settings:'FILL' 1" : "") + "\">" + icon + "</span>", null);
    }

    /** Stable palette/shape index for a name, so a player keeps the same avatar everywhere. */
    public static int indexFor(String name) {
        if (name == null) {
            return 0;
        }
        return Math.floorMod(name.toLowerCase(Locale.ROOT).hashCode(), 30);
    }

    public static String icon(String name) {
        return "<span class=\"material-symbols-rounded\">" + name + "</span>";
    }

    public static String icon(String name, int size) {
        return "<span class=\"material-symbols-rounded\" style=\"font-size:" + size + "px\">" + name + "</span>";
    }

    public static String iconStyled(String name, String style) {
        return "<span class=\"material-symbols-rounded\" style=\"" + style + "\">" + name + "</span>";
    }

    /** Design sw(): the M3 switch. {@code attrs} lets callers add name/value/data attributes. */
    public static String switchButton(boolean on, String ariaLabel, String attrs, boolean submit) {
        return "<button " + (submit ? "type=\"submit\"" : "type=\"button\"") + " class=\"m3-switch" + (on ? " is-on" : "")
                + "\" role=\"switch\" aria-checked=\"" + on + "\" aria-label=\"" + esc(ariaLabel) + "\""
                + (attrs == null ? "" : " " + attrs) + "><span></span></button>";
    }

    /** Design seg(): connected button-group radius for item {@code i} of {@code n}. */
    public static String segRadius(int i, int n, boolean on) {
        if (on || n == 1) {
            return "20px";
        }
        if (i == 0) {
            return "20px 6px 6px 20px";
        }
        if (i == n - 1) {
            return "6px 20px 20px 6px";
        }
        return "6px";
    }

    public static String segBg(boolean on) {
        return on ? "var(--p)" : "var(--sch)";
    }

    public static String segFg(boolean on) {
        return on ? "var(--op)" : "var(--onv)";
    }

    /** First/middle/last radius used by stacked list rows (design: 20px 20px 6px 6px / 6px / 6px 6px 20px 20px). */
    public static String stackRadius(int i, int n) {
        if (n <= 1) {
            return "20px";
        }
        if (i == 0) {
            return "20px 20px 6px 6px";
        }
        if (i == n - 1) {
            return "6px 6px 20px 20px";
        }
        return "6px";
    }

    public static String hidden(String name, String value) {
        return "<input type=\"hidden\" name=\"" + esc(name) + "\" value=\"" + esc(value) + "\">";
    }

    /** {@code <form>} posting a Dash action; {@code fields} are name/value pairs. */
    public static String actionForm(String action, String attrs, String inner, String... fields) {
        StringBuilder html = new StringBuilder("<form action=\"/action\" method=\"post\" class=\"m3-inline\"");
        if (attrs != null && !attrs.isBlank()) {
            html.append(' ').append(attrs);
        }
        html.append('>').append(hidden("action", action));
        for (int i = 0; i + 1 < fields.length; i += 2) {
            html.append(hidden(fields[i], fields[i + 1]));
        }
        return html.append(inner).append("</form>").toString();
    }

    /** {@code data-confirm-*} attributes understood by the runtime's M3 dialog. */
    public static String confirm(String icon, String title, String body, String cta, boolean danger) {
        return "data-confirm=\"" + esc(title) + "\" data-confirm-body=\"" + esc(body) + "\" data-confirm-cta=\"" + esc(cta)
                + "\" data-confirm-icon=\"" + esc(icon) + "\"" + (danger ? " data-confirm-danger" : "");
    }

    // ------------------------------------------------------------------ design components

    /** Card section (design: surface-container-low, 32px corners) with an icon header. */
    public static String section(String icon, String title, String headerExtra, String body) {
        return "<section style=\"break-inside:avoid;background:var(--scl);border-radius:32px;padding:20px;display:flex;flex-direction:column;gap:12px;min-width:0;box-sizing:border-box\">"
                + "<div style=\"display:flex;align-items:center;gap:10px;flex-wrap:wrap\"><span class=\"material-symbols-rounded\" style=\"color:var(--p)\">" + icon
                + "</span><h2 style=\"margin:0;font-size:16px;line-height:24px;font-weight:600;flex:1;min-width:0\">" + title + "</h2>"
                + (headerExtra == null ? "" : headerExtra) + "</div>" + body + "</section>";
    }

    /** Outlined text field with a notched label; {@code labelBg} must match the container behind it. */
    public static String field(String label, String control, String labelBg) {
        String styled = control.replaceFirst("<(input|select|textarea)(\\s)",
                "<$1 style=\"width:100%;box-sizing:border-box;min-height:52px;border-radius:12px;border:1px solid var(--ol);background:transparent;padding:0 16px;color:var(--on);font-family:inherit;font-size:15px;outline:none;box-shadow:none\" style-focus=\"border:2px solid var(--p);padding:0 15px\"$2");
        if (control.startsWith("<textarea")) {
            styled = styled.replace("padding:0 16px", "padding:14px 16px;line-height:22px;resize:vertical").replace("padding:0 15px", "padding:13px 15px");
        }
        return "<label class=\"m3-field\" style=\"position:relative;display:block;min-width:0\"><span style=\"position:absolute;top:-8px;left:12px;padding:0 4px;background:"
                + (labelBg == null ? "var(--scl)" : labelBg) + ";font-size:12px;line-height:16px;color:var(--onv);z-index:1;pointer-events:none\">" + esc(label) + "</span>" + styled + "</label>";
    }

    /** Buttons: kind = filled | tonal | outline | danger | text | warn. */
    public static String button(String kind, String icon, String label, String attrs) {
        String bg, fg, border = "0", radius = "20px", hover = "border-radius:14px";
        switch (kind) {
            case "filled" -> { bg = "var(--p)"; fg = "var(--op)"; radius = "16px"; hover = "border-radius:24px"; }
            case "tonal" -> { bg = "var(--sc2)"; fg = "var(--osc2)"; }
            case "danger" -> { bg = "var(--ec)"; fg = "var(--oec)"; }
            case "warn" -> { bg = "var(--warnc)"; fg = "var(--onwarnc)"; }
            case "outline" -> { bg = "transparent"; fg = "var(--p)"; border = "1px solid var(--ol)"; hover = "background:var(--scl)"; }
            default -> { bg = "transparent"; fg = "var(--p)"; hover = "background:var(--sch)"; }
        }
        return "<button " + (attrs == null || !attrs.contains("type=") ? "type=\"submit\" " : "") + (attrs == null ? "" : attrs + " ")
                + "style=\"height:48px;padding:0 " + (label == null || label.isEmpty() ? "0;width:48px" : "18px")
                + ";border:" + border + ";border-radius:" + radius + ";background:" + bg + ";color:" + fg
                + ";font-size:14px;font-weight:600;display:inline-flex;align-items:center;justify-content:center;gap:8px;cursor:pointer;white-space:nowrap;flex:none;box-sizing:border-box\" style-hover=\""
                + hover + "\">" + (icon == null ? "" : "<span class=\"material-symbols-rounded\" aria-hidden=\"true\" style=\"font-size:20px\">" + icon + "</span>")
                + (label == null ? "" : esc(label)) + "</button>";
    }

    /** Link styled as a design button. */
    public static String linkButton(String kind, String icon, String label, String href, String attrs) {
        return button(kind, icon, label, "type=\"button\"").replaceFirst("^<button type=\"button\" ", "<a href=\"" + esc(href) + "\" class=\"m3b\" " + (attrs == null ? "" : attrs + " "))
                .replaceFirst("</button>$", "</a>");
    }

    /**
     * Connected segmented links (design button group) for switching between sibling views. Each item is
     * {href, icon, label}; the active one is filled. Links use soft navigation so the switch keeps scroll.
     */
    public static String segLinks(String[][] items, String activeHref) {
        StringBuilder html = new StringBuilder("<div class=\"m3-seg\" role=\"tablist\" style=\"display:flex;gap:2px;flex:none;max-width:100%;overflow-x:auto;scrollbar-width:none\">");
        for (int i = 0; i < items.length; i++) {
            boolean on = items[i][0].equals(activeHref);
            String radius = on ? "24px" : i == 0 ? "24px 8px 8px 24px" : i == items.length - 1 ? "8px 24px 24px 8px" : "8px";
            html.append("<a href=\"").append(esc(items[i][0])).append("\" data-m3-soft role=\"tab\" aria-selected=\"").append(on).append("\" class=\"m3b\" style=\"height:48px;padding:0 18px;border-radius:")
                    .append(radius).append(";background:").append(on ? "var(--p)" : "var(--sch)").append(";color:").append(on ? "var(--op)" : "var(--onv)")
                    .append(";font-size:15px;font-weight:600;display:flex;align-items:center;gap:8px;white-space:nowrap;flex:none;transition:border-radius .3s var(--exp),background .25s,color .25s\"")
                    .append(on ? "" : " style-hover=\"border-radius:16px\"").append("><span class=\"material-symbols-rounded\" style=\"font-size:20px;font-variation-settings:'FILL' ")
                    .append(on ? "1" : "0").append("\">").append(items[i][1]).append("</span>").append(esc(items[i][2])).append("</a>");
        }
        return html.append("</div>").toString();
    }

    /** Status chip; tone = ok | warn | err | info | primary | neutral. */
    public static String chip(String text, String tone) {
        String[] c = switch (tone == null ? "" : tone) {
            case "ok" -> new String[]{"var(--okc)", "var(--onokc)"};
            case "warn" -> new String[]{"var(--warnc)", "var(--onwarnc)"};
            case "err" -> new String[]{"var(--ec)", "var(--oec)"};
            case "info" -> new String[]{"var(--sc2)", "var(--osc2)"};
            case "primary" -> new String[]{"var(--pc)", "var(--opc)"};
            case "tertiary" -> new String[]{"var(--tc)", "var(--otc)"};
            default -> new String[]{"var(--schh)", "var(--onv)"};
        };
        return "<span style=\"height:24px;padding:0 10px;border-radius:12px;background:" + c[0] + ";color:" + c[1]
                + ";font-size:12px;font-weight:700;display:inline-flex;align-items:center;gap:4px;white-space:nowrap;flex:none\">" + esc(text) + "</span>";
    }

    /** List row on the page background colour (design: rows inside cards). */
    public static String row(String icon, String title, String sub, String trailing, String radius) {
        return "<div style=\"display:flex;align-items:center;gap:12px;padding:10px 14px;border-radius:" + (radius == null ? "16px" : radius)
                + ";background:var(--bg);min-width:0\">" + (icon == null ? "" : "<span class=\"material-symbols-rounded\" style=\"color:var(--onv);font-size:20px\">" + icon + "</span>")
                + "<div style=\"flex:1;min-width:0\"><div style=\"font-weight:600;overflow-wrap:anywhere\">" + title + "</div>"
                + (sub == null || sub.isEmpty() ? "" : "<div style=\"font-size:12px;line-height:16px;color:var(--onv);overflow-wrap:anywhere\">" + sub + "</div>")
                + "</div>" + (trailing == null ? "" : trailing) + "</div>";
    }

    /** Inline notice; tone = ok | warn | err | info. */
    public static String banner(String icon, String text, String tone) {
        String[] c = switch (tone == null ? "" : tone) {
            case "ok" -> new String[]{"var(--okc)", "var(--onokc)"};
            case "warn" -> new String[]{"var(--warnc)", "var(--onwarnc)"};
            case "err" -> new String[]{"var(--ec)", "var(--oec)"};
            default -> new String[]{"var(--sc2)", "var(--osc2)"};
        };
        return "<div role=\"" + ("err".equals(tone) ? "alert" : "status") + "\" style=\"display:flex;align-items:center;gap:12px;padding:14px 16px;border-radius:20px;background:" + c[0] + ";color:" + c[1]
                + ";font-weight:500\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">" + icon + "</span><span style=\"flex:1;min-width:0;overflow-wrap:anywhere\">" + text + "</span></div>";
    }

    /** Empty state (design: "This folder is empty"). */
    public static String empty(String icon, String title, String body) {
        return "<div style=\"padding:40px 24px;display:flex;flex-direction:column;align-items:center;gap:10px;background:var(--bg);border-radius:24px;color:var(--onv);text-align:center\">"
                + "<span class=\"material-symbols-rounded\" aria-hidden=\"true\" style=\"font-size:36px\">" + icon + "</span><div style=\"font-size:16px;font-weight:600;color:var(--on)\">" + esc(title)
                + "</div>" + (body == null ? "" : "<div>" + esc(body) + "</div>") + "</div>";
    }

    public static String esc(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(text.length() + 16);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '&' -> out.append("&amp;");
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '"' -> out.append("&quot;");
                case '\'' -> out.append("&#39;");
                default -> out.append(c);
            }
        }
        return out.toString();
    }

    /** JSON string literal that is also safe inside a {@code <script>} element. */
    public static String json(String value) {
        if (value == null) {
            return "null";
        }
        StringBuilder out = new StringBuilder(value.length() + 8).append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case '<' -> out.append("\\u003c");
                case '>' -> out.append("\\u003e");
                case '&' -> out.append("\\u0026");
                case ' ' -> out.append("\\u2028");
                case ' ' -> out.append("\\u2029");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"').toString();
    }

    /** Minecraft formatting codes stripped ("§bSurvival" -> "Survival"). */
    public static String stripFormatting(String text) {
        if (text == null) {
            return "";
        }
        return text.replaceAll("(?i)[§&][0-9A-FK-ORX]", "");
    }

    /** Thousands separators like the design's toLocaleString('en-US'). */
    public static String num(long value) {
        return String.format(Locale.ROOT, "%,d", value);
    }

    public static String f1(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    private static String f2(double value) {
        return String.format(Locale.ROOT, "%.2f", value);
    }
}
