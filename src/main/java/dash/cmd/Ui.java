package dash.cmd;

import java.util.List;

/**
 * The visual language of {@code /dash} in chat, in one place: header bar, divider, section title, buttons, rows, notes and
 * the paging footer. Every command builds its output from these pieces, so the hub, the ticket list, the status card and the
 * messages after an action all look like one product. Text goes through {@link Tr}; colours come from {@link Palette}.
 */
public final class Ui {
    /** Width of the divider in characters of the box-drawing glyph. */
    public static final int DIVIDER_WIDTH = 32;

    /** The colour role of a button. */
    public enum Role {
        PRIMARY(Palette.ACCENT), SECONDARY(Palette.TERTIARY), SUCCESS(Palette.OK), WARN(Palette.WARN), DANGER(Palette.ERR),
        NEUTRAL(Palette.MUTED);

        final int rgb;

        Role(int rgb) {
            this.rgb = rgb;
        }
    }

    public enum Level { OK, ERROR, INFO, WARN }

    private final Tr tr;

    public Ui(Tr tr) {
        this.tr = tr;
    }

    public Tr tr() {
        return tr;
    }

    // ------------------------------------------------------------------ frame

    /**
     * The two header lines: product, version and server name; then the live line (players, TPS, uptime). {@code platform}
     * may be null in tests.
     */
    public List<Line> header(CmdPlatform platform, String subtitle) {
        Line title = Line.empty().text("▌ ", Palette.ACCENT)
                .bold(platform == null ? "Dash" : platform.productName(), Palette.TEXT);
        if (subtitle != null && !subtitle.isBlank()) {
            title.text("  ·  ", Palette.FAINT).text(subtitle, Palette.ACCENT_SOFT);
        }
        if (platform != null) {
            title.text("  ·  ", Palette.FAINT).text(platform.serverName(), Palette.MUTED);
            title.text("  v" + platform.version(), Palette.FAINT);
        }
        Line live = Line.empty().text("▌ ", Palette.FAINT);
        if (platform != null) {
            double tps = platform.tps();
            live.text("● ", Palette.OK).text(tr.t("{0} online", platform.online() + "/" + platform.maxPlayers()), Palette.TEXT);
            if (!Double.isNaN(tps)) {
                live.text("  ·  ", Palette.FAINT).text("TPS " + Fmt.oneDecimal(Math.min(20.0, tps)), tpsColor(tps));
            }
            live.text("  ·  ", Palette.FAINT).text(tr.t("up {0}", Fmt.duration(platform.uptimeMillis())), Palette.MUTED);
        }
        return List.of(title, live);
    }

    public static int tpsColor(double tps) {
        if (Double.isNaN(tps)) {
            return Palette.MUTED;
        }
        return tps >= 19.0 ? Palette.OK : tps >= 15.0 ? Palette.WARN : Palette.ERR;
    }

    public Line divider() {
        return Line.of("─".repeat(DIVIDER_WIDTH), Palette.FAINT);
    }

    /** A section title: accent bar and upper-case label. */
    public Line section(String title) {
        return Line.empty().text("▌ ", Palette.ACCENT).bold(title.toUpperCase(java.util.Locale.ROOT), Palette.ACCENT);
    }

    /** A sub title inside a card (the name of the thing being shown). */
    public Line title(String text) {
        return Line.empty().text("▌ ", Palette.ACCENT).bold(text, Palette.TEXT);
    }

    // ------------------------------------------------------------------ buttons

    /** A hover text: bold title, a short explanation and the click hint. */
    public static Line hover(String title, String body, String action) {
        Line h = Line.empty().bold(title, Palette.ACCENT_SOFT);
        if (body != null && !body.isBlank()) {
            h.text("\n", -1).text(body, Palette.MUTED);
        }
        if (action != null && !action.isBlank()) {
            h.text("\n", -1).text("› " + action, Palette.ACCENT);
        }
        return h;
    }

    /** {@code [Label]} that runs {@code command} (as the player) when clicked. */
    public Line button(String label, Role role, String command, String hoverTitle, String hoverBody) {
        return Line.empty().interactive("[" + label + "]", role.rgb, true, false,
                hover(hoverTitle, hoverBody, tr.t("Click to run {0}", command)), new Line.Click(Line.ClickKind.RUN, command));
    }

    /** {@code [Label]} that puts {@code command} into the chat box (for commands that need more text). */
    public Line suggest(String label, Role role, String command, String hoverTitle, String hoverBody) {
        return Line.empty().interactive("[" + label + "]", role.rgb, true, false,
                hover(hoverTitle, hoverBody, tr.t("Click to type {0}", command.trim() + "...")),
                new Line.Click(Line.ClickKind.SUGGEST, command));
    }

    /** {@code [Label]} that opens an address in the browser. */
    public Line link(String label, Role role, String url, String hoverTitle, String hoverBody) {
        return Line.empty().interactive("[" + label + "]", role.rgb, true, false,
                hover(hoverTitle, hoverBody, tr.t("Click to open in your browser")), new Line.Click(Line.ClickKind.OPEN_URL, url));
    }

    /** A piece of text that runs a command when clicked (a name in a list, an id). */
    public Line clickable(String text, int rgb, String command, String hoverTitle, String hoverBody) {
        return Line.empty().interactive(text, rgb, false, false,
                hover(hoverTitle, hoverBody, tr.t("Click to run {0}", command)), new Line.Click(Line.ClickKind.RUN, command));
    }

    /** Text that copies a value to the clipboard when clicked. */
    public Line copyable(String text, int rgb, String value, String hoverTitle) {
        return Line.empty().interactive(text, rgb, false, false, hover(hoverTitle, null, tr.t("Click to copy")),
                new Line.Click(Line.ClickKind.COPY, value));
    }

    /** A row of buttons separated by a space. */
    public static Line buttons(Line... buttons) {
        Line row = Line.empty().text("  ", -1);
        boolean first = true;
        for (Line b : buttons) {
            if (b == null || b.isEmpty()) {
                continue;
            }
            if (!first) {
                row.text(" ", -1);
            }
            row.add(b);
            first = false;
        }
        return row;
    }

    // ------------------------------------------------------------------ rows and notes

    /** {@code label  value}: the label muted, the value in the given colour. */
    public Line kv(String label, String value, int valueRgb) {
        return Line.empty().text("  " + label + "  ", Palette.MUTED).text(value, valueRgb);
    }

    /** A one-line result of an action or an error. */
    public Line note(Level level, String text) {
        return switch (level) {
            case OK -> Line.empty().text("✔ ", Palette.OK).text(text, Palette.TEXT);
            case ERROR -> Line.empty().text("✖ ", Palette.ERR).text(text, Palette.ERR);
            case WARN -> Line.empty().text("! ", Palette.WARN).text(text, Palette.WARN);
            default -> Line.empty().text("i ", Palette.TERTIARY).text(text, Palette.MUTED);
        };
    }

    /** A short, muted line (explanations, empty states). */
    public Line hint(String text) {
        return Line.empty().text("  " + text, Palette.MUTED);
    }

    public Line bullet(int rgb) {
        return Line.of("  ● ", rgb);
    }

    /** "3 open tickets": the count in colour, the sentence next to it, singular or plural. */
    public Line count(int n, String oneKey, String manyKey, int zeroRgb, int nonZeroRgb) {
        String text = tr.t(n == 1 ? oneKey : manyKey, n);
        return Line.empty().text(text, n == 0 ? zeroRgb : nonZeroRgb);
    }

    /** The footer of a paged list: previous, page number, next. Empty when there is only one page. */
    public Line pager(Pager<?> pager, String commandBase) {
        if (pager.pages() <= 1) {
            return Line.empty();
        }
        Line l = Line.empty().text("  ", -1);
        if (pager.hasPrev()) {
            l.add(button("«", Role.NEUTRAL, commandBase + " " + (pager.page() - 1), tr.t("Previous page"), null));
        } else {
            l.text("[«]", Palette.FAINT);
        }
        l.text("  " + tr.t("Page {0} of {1}", pager.page(), pager.pages()) + "  ", Palette.MUTED);
        if (pager.hasNext()) {
            l.add(button("»", Role.NEUTRAL, commandBase + " " + (pager.page() + 1), tr.t("Next page"), null));
        } else {
            l.text("[»]", Palette.FAINT);
        }
        return l;
    }

    /** The "back to the hub" button used at the end of a card. */
    public Line back(String command, String label) {
        return Line.empty().text("  ", -1).add(button("‹ " + label, Role.NEUTRAL, command, tr.t("Back"), null));
    }
}
