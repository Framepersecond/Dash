package dash.cmd;

/**
 * The colours of the in-game interface. They are the tokens of the web panel's dark theme ({@code dash-m3.css}: primary
 * {@code --p}, on-primary-container {@code --opc}, tertiary {@code --t}, ok, warn, text, text-variant), so a player who
 * looks at the panel and at the chat sees one product. Chat has a dark background, so the dark values are the ones to use.
 */
public final class Palette {
    private Palette() {
    }

    /** Panel primary ({@code --p}): headers, section titles, primary buttons. */
    public static final int ACCENT = 0x4FD8EB;
    /** Panel on-primary-container ({@code --opc}): hover titles, highlights. */
    public static final int ACCENT_SOFT = 0x97F0FF;
    /** Panel tertiary ({@code --t}): secondary buttons, informational notes. */
    public static final int TERTIARY = 0xBAC6EA;
    /** Panel ok ({@code --ok}). */
    public static final int OK = 0x7DDC95;
    /** Panel warn ({@code --warn}). */
    public static final int WARN = 0xFFB951;
    /** Panel error. */
    public static final int ERR = 0xFFB4AB;
    /** Panel text ({@code --on}). */
    public static final int TEXT = 0xDEE3E5;
    /** Panel text variant ({@code --onv}), a little dimmer. */
    public static final int MUTED = 0xA9B6B9;
    /** Dividers and decoration: the panel's outline variant, lightened for the dark chat. */
    public static final int FAINT = 0x5F7377;
}
