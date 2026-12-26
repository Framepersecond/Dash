package dash.cmd;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * One line of in-game chat in a platform-free form: a list of styled pieces with optional hover text and click action.
 * Paper turns it into an Adventure component, ForgeDash and FabricDash into a vanilla component, the console into plain
 * text. All in-game output of {@code /dash} is built from this class, so the three platforms look the same.
 */
public final class Line {

    /** What a click does. {@code RUN} sends the command as the player, {@code SUGGEST} only fills the chat box. */
    public enum ClickKind { OPEN_URL, RUN, SUGGEST, COPY }

    public record Click(ClickKind kind, String value) {
    }

    /** One piece of text. {@code rgb} is 0xRRGGBB, or -1 for the client default. */
    public record Seg(String text, int rgb, boolean bold, boolean italic, boolean underline, Line hover, Click click) {
        public Seg {
            text = text == null ? "" : text;
        }
    }

    private final List<Seg> segs = new ArrayList<>();

    public static Line empty() {
        return new Line();
    }

    public static Line of(String text, int rgb) {
        return new Line().text(text, rgb);
    }

    public Line text(String text, int rgb) {
        if (text != null && !text.isEmpty()) {
            segs.add(new Seg(text, rgb, false, false, false, null, null));
        }
        return this;
    }

    public Line bold(String text, int rgb) {
        if (text != null && !text.isEmpty()) {
            segs.add(new Seg(text, rgb, true, false, false, null, null));
        }
        return this;
    }

    public Line italic(String text, int rgb) {
        if (text != null && !text.isEmpty()) {
            segs.add(new Seg(text, rgb, false, true, false, null, null));
        }
        return this;
    }

    public Line add(Seg seg) {
        segs.add(seg);
        return this;
    }

    public Line add(Line other) {
        if (other != null) {
            segs.addAll(other.segs);
        }
        return this;
    }

    /** A piece with hover text and a click action ({@code hover} and {@code click} may be null). */
    public Line interactive(String text, int rgb, boolean bold, boolean underline, Line hover, Click click) {
        if (text != null && !text.isEmpty()) {
            segs.add(new Seg(text, rgb, bold, false, underline, hover, click));
        }
        return this;
    }

    public Line space() {
        return text(" ", -1);
    }

    public boolean isEmpty() {
        return segs.isEmpty();
    }

    public List<Seg> segments() {
        return Collections.unmodifiableList(segs);
    }

    /** The text without any styling (console output, tests, logs). */
    public String plain() {
        StringBuilder sb = new StringBuilder();
        for (Seg s : segs) {
            sb.append(s.text());
        }
        return sb.toString();
    }

    /**
     * Plain text for the console: like {@link #plain()}, with the target of every "open this address" piece appended when the
     * text itself does not show it.
     */
    public String console() {
        StringBuilder sb = new StringBuilder();
        for (Seg s : segs) {
            sb.append(s.text());
            if (s.click() != null && s.click().kind() == ClickKind.OPEN_URL && !s.text().contains(s.click().value())) {
                sb.append(" (").append(s.click().value()).append(')');
            }
        }
        return sb.toString();
    }

    @Override
    public String toString() {
        return plain();
    }
}
