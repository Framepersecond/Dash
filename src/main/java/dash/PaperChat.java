package dash;

import dash.cmd.Line;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;

import java.util.List;

/** Turns the platform-free {@link Line} of the {@code /dash} engine into Adventure components, and sends them. */
final class PaperChat {
    private PaperChat() {
    }

    static Component render(Line line) {
        Component out = Component.empty();
        for (Line.Seg seg : line.segments()) {
            Style.Builder style = Style.style();
            if (seg.rgb() >= 0) {
                style.color(TextColor.color(seg.rgb()));
            }
            if (seg.bold()) {
                style.decoration(TextDecoration.BOLD, true);
            }
            if (seg.italic()) {
                style.decoration(TextDecoration.ITALIC, true);
            }
            if (seg.underline()) {
                style.decoration(TextDecoration.UNDERLINED, true);
            }
            Component piece = Component.text(seg.text()).style(style.build());
            if (seg.hover() != null && !seg.hover().isEmpty()) {
                piece = piece.hoverEvent(HoverEvent.showText(render(seg.hover())));
            }
            if (seg.click() != null) {
                ClickEvent click = click(seg.click());
                if (click != null) {
                    piece = piece.clickEvent(click);
                }
            }
            out = out.append(piece);
        }
        return out;
    }

    /** Only well-formed clicks are attached: a web address must be http or https, a command must start with a slash. */
    private static ClickEvent click(Line.Click c) {
        String v = c.value() == null ? "" : c.value();
        return switch (c.kind()) {
            case OPEN_URL -> v.startsWith("https://") || v.startsWith("http://") ? ClickEvent.openUrl(v) : null;
            case RUN -> v.startsWith("/") ? ClickEvent.runCommand(v) : null;
            case SUGGEST -> v.startsWith("/") ? ClickEvent.suggestCommand(v) : null;
            case COPY -> ClickEvent.copyToClipboard(v);
        };
    }

    /** Sends the lines: components to players, plain text (addresses spelled out) to the console. */
    static void send(CommandSender to, List<Line> lines) {
        boolean console = to instanceof ConsoleCommandSender || !(to instanceof org.bukkit.entity.Player);
        for (Line line : lines) {
            if (console) {
                to.sendMessage(line.console());
            } else {
                Compat.send(to, render(line));
            }
        }
    }
}
