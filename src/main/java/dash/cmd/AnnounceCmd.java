package dash.cmd;

import dash.cmd.Ui.Level;
import dash.cmd.Ui.Role;

import java.util.List;

/**
 * {@code /dash announce <text>}: the panel's chat broadcast. Same prefix, same 256 character limit, same audit action
 * ({@code BROADCAST}) as the panel; the text is plain chat text (no commands, no formatting codes).
 */
public final class AnnounceCmd implements Sub {
    static final int MAX = 256;
    static final String PREFIX = "[SERVER] ";

    @Override
    public String name() {
        return "announce";
    }

    @Override
    public List<String> aliases() {
        return List.of("broadcast");
    }

    @Override
    public boolean visible(Ctx c) {
        return c.access.can(Perm.CHAT_SEND);
    }

    @Override
    public String describe(Ctx c) {
        return c.t("Send a message to everybody");
    }

    @Override
    public String usage() {
        return "announce <text>";
    }

    @Override
    public Line hubButton(Ctx c) {
        return c.ui.suggest(c.t("Announce"), Role.SECONDARY, "/dash announce ", c.t("Announce"), c.t("Type the message after the command. Everybody sees it."));
    }

    /** The text that is broadcast: control and formatting characters removed, trimmed; empty when nothing is left. */
    public static String clean(String raw) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if (ch == '\u00A7') {
                continue;
            }
            sb.append(Character.isISOControl(ch) ? ' ' : ch);
        }
        return sb.toString().replaceAll("\\s+", " ").trim();
    }

    @Override
    public void run(Ctx c, Args args, Out out) {
        String text = clean(args.from(0));
        if (text.isEmpty()) {
            out.add(c.ui.note(Level.ERROR, c.t("Write the message after the command: /dash announce <text>")));
            return;
        }
        if (text.length() > MAX) {
            out.add(c.ui.note(Level.ERROR, c.t("The message is too long (limit {0} characters).", MAX)));
            return;
        }
        if (!c.allowChange()) {
            out.add(c.ui.note(Level.WARN, c.t("Slow down a little and try again in a minute.")));
            return;
        }
        c.platform.broadcast(Line.empty().bold(PREFIX, Palette.WARN).text(text, Palette.TEXT));
        c.access.audit("BROADCAST", PREFIX + text);
        out.add(c.ui.note(Level.OK, c.t("Sent to everybody.")));
    }
}
