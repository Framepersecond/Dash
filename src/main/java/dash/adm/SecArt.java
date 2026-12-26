package dash.adm;

import java.util.Set;

/**
 * Flat illustrations for the right side of a page header. They are drawn with the tone colours of the header
 * (classes f, f2, b, t, s in {@code sec-base.css}) and carry no text, so they need no translation.
 */
public final class SecArt {
    public static final Set<String> KINDS = Set.of("sessions", "gate-open", "gate-closed", "chain", "chain-broken", "bridge", "shield", "network", "people", "data", "shield-warn");

    private static final String HEAD = "<svg class=\"sx-art\" stroke-width=\"4\" viewBox=\"0 0 240 150\" role=\"presentation\" focusable=\"false\">";

    private SecArt() {
    }

    /** The SVG for {@code kind}, or an empty string for an unknown kind. */
    public static String svg(String kind) {
        String body = switch (kind == null ? "" : kind) {
            case "sessions" -> sessions();
            case "gate-open" -> gate(true);
            case "gate-closed" -> gate(false);
            case "chain" -> chain(false);
            case "chain-broken" -> chain(true);
            case "bridge" -> bridge();
            case "shield" -> shield(false);
            case "shield-warn" -> shield(true);
            case "network" -> network();
            case "people" -> people();
            case "data" -> data();
            default -> "";
        };
        return body.isEmpty() ? "" : HEAD + body + "</svg>";
    }

    private static String sessions() {
        return "<rect class=\"f2\" x=\"10\" y=\"38\" width=\"108\" height=\"68\" rx=\"9\"/>"
                + "<rect class=\"b\" x=\"18\" y=\"46\" width=\"92\" height=\"52\" rx=\"5\"/>"
                + "<rect class=\"f\" x=\"26\" y=\"56\" width=\"44\" height=\"7\" rx=\"3.5\"/><rect class=\"f2\" x=\"26\" y=\"70\" width=\"62\" height=\"6\" rx=\"3\"/><rect class=\"f2\" x=\"26\" y=\"82\" width=\"30\" height=\"6\" rx=\"3\"/>"
                + "<rect class=\"f\" x=\"2\" y=\"108\" width=\"124\" height=\"11\" rx=\"5.5\"/>"
                + "<rect class=\"f\" x=\"134\" y=\"22\" width=\"70\" height=\"96\" rx=\"12\"/>"
                + "<rect class=\"b\" x=\"141\" y=\"30\" width=\"56\" height=\"78\" rx=\"6\"/>"
                + "<circle class=\"f\" cx=\"169\" cy=\"58\" r=\"11\"/><rect class=\"f2\" x=\"150\" y=\"78\" width=\"38\" height=\"6\" rx=\"3\"/><rect class=\"f2\" x=\"156\" y=\"90\" width=\"26\" height=\"6\" rx=\"3\"/>"
                + "<rect class=\"f2\" x=\"192\" y=\"56\" width=\"40\" height=\"80\" rx=\"10\" style=\"stroke:var(--tb)\" stroke-width=\"5\"/>"
                + "<rect class=\"b\" x=\"198\" y=\"64\" width=\"28\" height=\"58\" rx=\"5\"/><circle class=\"f\" cx=\"212\" cy=\"78\" r=\"6\"><animate attributeName=\"opacity\" values=\"1;.35;1\" dur=\"2.4s\" repeatCount=\"indefinite\"/></circle>";
    }

    private static String gate(boolean open) {
        StringBuilder b = new StringBuilder();
        b.append("<rect class=\"f\" x=\"30\" y=\"24\" width=\"16\" height=\"110\" rx=\"7\"/><rect class=\"f\" x=\"194\" y=\"24\" width=\"16\" height=\"110\" rx=\"7\"/>");
        b.append("<circle class=\"f\" cx=\"38\" cy=\"22\" r=\"9\"/><circle class=\"f\" cx=\"202\" cy=\"22\" r=\"9\"/>");
        if (open) {
            b.append("<polygon class=\"f2\" points=\"50,44 84,34 84,120 50,126\"/><polygon class=\"f2\" points=\"190,44 156,34 156,120 190,126\"/>");
            b.append("<path class=\"s\" d=\"M62 58 L76 54 M62 78 L76 76 M62 98 L76 98\"/><path class=\"s\" d=\"M178 58 L164 54 M178 78 L164 76 M178 98 L164 98\"/>");
            b.append("<circle class=\"f\" cx=\"120\" cy=\"58\" r=\"8\"/><circle class=\"f2\" cx=\"120\" cy=\"84\" r=\"8\"/><circle class=\"f2\" cx=\"120\" cy=\"110\" r=\"8\"/>");
        } else {
            b.append("<rect class=\"f2\" x=\"50\" y=\"44\" width=\"68\" height=\"82\" rx=\"8\"/><rect class=\"f2\" x=\"122\" y=\"44\" width=\"68\" height=\"82\" rx=\"8\"/>");
            b.append("<path class=\"s\" d=\"M68 58 V112 M84 58 V112 M100 58 V112 M140 58 V112 M156 58 V112 M172 58 V112\" opacity=\".55\"/>");
            b.append("<rect class=\"f\" x=\"102\" y=\"84\" width=\"36\" height=\"30\" rx=\"8\"/><path class=\"s\" d=\"M109 84 V76 a11 11 0 0 1 22 0 V84\"/><circle class=\"b\" cx=\"120\" cy=\"99\" r=\"4.5\"/>");
        }
        b.append("<rect class=\"f2\" x=\"14\" y=\"134\" width=\"212\" height=\"8\" rx=\"4\"/>");
        return b.toString();
    }

    private static String chain(boolean broken) {
        StringBuilder b = new StringBuilder();
        b.append("<rect class=\"s\" x=\"8\" y=\"50\" width=\"62\" height=\"34\" rx=\"17\" stroke-width=\"8\"/>");
        b.append("<rect class=\"s\" x=\"56\" y=\"66\" width=\"62\" height=\"34\" rx=\"17\" stroke-width=\"8\" opacity=\".8\"/>");
        if (broken) {
            b.append("<rect class=\"s\" x=\"130\" y=\"50\" width=\"36\" height=\"34\" rx=\"17\" stroke-width=\"8\" stroke-dasharray=\"20 12\" opacity=\".5\"/>");
            b.append("<rect class=\"s\" x=\"176\" y=\"66\" width=\"58\" height=\"34\" rx=\"17\" stroke-width=\"8\" opacity=\".8\"/>");
            b.append("<circle class=\"f\" cx=\"122\" cy=\"34\" r=\"20\"/><path class=\"s\" style=\"stroke:var(--tb)\" d=\"M113 25 L131 43 M131 25 L113 43\"/>");
        } else {
            b.append("<rect class=\"s\" x=\"104\" y=\"50\" width=\"62\" height=\"34\" rx=\"17\" stroke-width=\"8\"/>");
            b.append("<rect class=\"s\" x=\"152\" y=\"66\" width=\"62\" height=\"34\" rx=\"17\" stroke-width=\"8\" opacity=\".8\"/>");
            b.append("<circle class=\"f\" cx=\"196\" cy=\"34\" r=\"20\"/><path class=\"s\" style=\"stroke:var(--tb)\" d=\"M186 34 L193 41 L206 27\"/>");
        }
        b.append("<rect class=\"f2\" x=\"12\" y=\"116\" width=\"216\" height=\"8\" rx=\"4\"/><rect class=\"f\" x=\"12\" y=\"116\" width=\"").append(broken ? "112" : "216").append("\" height=\"8\" rx=\"4\"/>");
        return b.toString();
    }

    private static String bridge() {
        return "<rect class=\"f2\" x=\"6\" y=\"40\" width=\"72\" height=\"70\" rx=\"14\"/><rect class=\"b\" x=\"14\" y=\"48\" width=\"56\" height=\"54\" rx=\"8\"/>"
                + "<rect class=\"f\" x=\"22\" y=\"58\" width=\"30\" height=\"7\" rx=\"3.5\"/><rect class=\"f2\" x=\"22\" y=\"72\" width=\"40\" height=\"6\" rx=\"3\"/><rect class=\"f2\" x=\"22\" y=\"84\" width=\"24\" height=\"6\" rx=\"3\"/>"
                + "<rect class=\"f\" x=\"162\" y=\"40\" width=\"72\" height=\"70\" rx=\"14\"/><rect class=\"b\" x=\"170\" y=\"48\" width=\"56\" height=\"54\" rx=\"8\"/>"
                + "<circle class=\"f2\" cx=\"198\" cy=\"68\" r=\"11\"/><rect class=\"f2\" x=\"180\" y=\"86\" width=\"36\" height=\"7\" rx=\"3.5\"/>"
                + "<path class=\"s dash\" d=\"M84 75 H156\" stroke-dasharray=\"6 9\"/>"
                + "<circle class=\"f\" cx=\"120\" cy=\"75\" r=\"22\"/><circle class=\"b\" cx=\"113\" cy=\"75\" r=\"6\"/><path class=\"s\" style=\"stroke:var(--tb)\" stroke-width=\"4\" d=\"M119 75 H134 M128 75 V82\"/>"
                + "<path class=\"s\" d=\"M96 120 a30 14 0 0 0 48 0\" opacity=\".6\"/><path class=\"s\" d=\"M141 114 l4 7 l-8 2\" opacity=\".6\"/>";
    }

    private static String shield(boolean warn) {
        return "<path class=\"f2\" d=\"M120 8 L190 34 V80 C190 114 158 136 120 146 C82 136 50 114 50 80 V34 Z\"/>"
                + "<path class=\"f\" d=\"M120 24 L174 44 V80 C174 106 150 123 120 132 C90 123 66 106 66 80 V44 Z\"/>"
                + (warn ? "<path class=\"s\" style=\"stroke:var(--tb)\" stroke-width=\"8\" d=\"M120 58 V90\"/><circle class=\"b\" cx=\"120\" cy=\"108\" r=\"6\"/>"
                : "<path class=\"s\" style=\"stroke:var(--tb)\" stroke-width=\"7\" d=\"M98 80 L114 96 L144 62\"/>");
    }

    private static String network() {
        return "<path class=\"s\" d=\"M120 76 L48 44 M120 76 L192 44 M120 76 L56 118 M120 76 L186 116\" stroke-width=\"3\" opacity=\".6\"/>"
                + "<circle class=\"f2\" cx=\"48\" cy=\"44\" r=\"15\"/><circle class=\"f2\" cx=\"192\" cy=\"44\" r=\"15\"/><circle class=\"f2\" cx=\"56\" cy=\"118\" r=\"15\"/><circle class=\"f2\" cx=\"186\" cy=\"116\" r=\"15\"/>"
                + "<circle class=\"f\" cx=\"120\" cy=\"76\" r=\"28\"/><path class=\"s\" style=\"stroke:var(--tb)\" stroke-width=\"5\" d=\"M120 62 V90 M106 76 H134\"/>";
    }

    private static String people() {
        return "<circle class=\"f2\" cx=\"64\" cy=\"84\" r=\"40\"/><circle class=\"b\" cx=\"64\" cy=\"72\" r=\"12\"/><path class=\"b\" d=\"M42 112 a22 20 0 0 1 44 0 a40 40 0 0 1 -44 0\"/>"
                + "<circle class=\"f2\" cx=\"176\" cy=\"84\" r=\"40\"/><circle class=\"b\" cx=\"176\" cy=\"72\" r=\"12\"/><path class=\"b\" d=\"M154 112 a22 20 0 0 1 44 0 a40 40 0 0 1 -44 0\"/>"
                + "<circle class=\"f\" cx=\"120\" cy=\"76\" r=\"48\" style=\"stroke:var(--tb)\" stroke-width=\"6\"/><circle class=\"b\" cx=\"120\" cy=\"62\" r=\"15\"/><path class=\"b\" d=\"M92 108 a28 26 0 0 1 56 0 a48 48 0 0 1 -56 0\"/>";
    }

    private static String data() {
        return "<rect class=\"f2\" x=\"52\" y=\"14\" width=\"110\" height=\"124\" rx=\"14\"/><rect class=\"b\" x=\"60\" y=\"22\" width=\"94\" height=\"108\" rx=\"8\"/>"
                + "<rect class=\"f\" x=\"72\" y=\"36\" width=\"46\" height=\"8\" rx=\"4\"/><rect class=\"f2\" x=\"72\" y=\"54\" width=\"70\" height=\"6\" rx=\"3\"/><rect class=\"f2\" x=\"72\" y=\"68\" width=\"60\" height=\"6\" rx=\"3\"/><rect class=\"f2\" x=\"72\" y=\"82\" width=\"66\" height=\"6\" rx=\"3\"/>"
                + "<circle class=\"f\" cx=\"166\" cy=\"98\" r=\"30\" style=\"stroke:var(--tb)\" stroke-width=\"6\"/><rect class=\"b\" x=\"152\" y=\"98\" width=\"28\" height=\"20\" rx=\"5\"/>"
                + "<path class=\"s\" style=\"stroke:var(--tb)\" stroke-width=\"5\" d=\"M158 98 v-6 a8 8 0 0 1 16 0 v6\"/>";
    }
}
