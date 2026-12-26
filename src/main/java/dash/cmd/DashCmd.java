package dash.cmd;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.function.LongSupplier;

/**
 * The engine behind {@code /dash}: finds the sub command, builds the context (sender, panel permissions, language) and
 * returns the lines to show. The platform command classes only translate their command API into {@link Actor} and words
 * and the lines into their own chat components; legacy sub commands that stay in the platform class are not known here.
 */
public final class DashCmd {
    private final List<Sub> subs;
    private final LongSupplier clock;
    private volatile Function<Ctx, List<Line>> legacyHelp = c -> List.of();

    public DashCmd(List<Sub> subs, LongSupplier clock) {
        this.subs = List.copyOf(subs);
        this.clock = clock;
    }

    /** The engine with every sub command of this package. */
    public static DashCmd standard() {
        return new DashCmd(List.of(new TicketsCmd(), new WhitelistCmd(), new AppealsCmd(), new UpdatesCmd(), new StatusCmd(),
                new PlayersCmd(), new PlayersCmd.Kick(), new BackupCmd(), new SwitchCmd(), new AnnounceCmd(), new GameruleCmd(), new AuditCmd(),
                new SecurityCmd(), new PanelCmd()), System::currentTimeMillis);
    }

    /** Lets the platform add its own commands (register, restart...) to {@code /dash help}. */
    public DashCmd legacyHelp(Function<Ctx, List<Line>> lines) {
        this.legacyHelp = lines == null ? c -> List.of() : lines;
        return this;
    }

    public List<Sub> subs() {
        return subs;
    }

    /** The sub command with this name or alias, or null. */
    public Sub find(String word) {
        String w = word == null ? "" : word.toLowerCase(Locale.ROOT);
        for (Sub s : subs) {
            if (s.name().equals(w) || s.aliases().contains(w)) {
                return s;
            }
        }
        return null;
    }

    /** True when the engine answers this word (the bare command, "help" and every sub command it has). */
    public boolean handles(String word) {
        String w = word == null ? "" : word.toLowerCase(Locale.ROOT);
        return w.isEmpty() || w.equals("help") || w.equals("hub") || find(w) != null;
    }

    public Ctx context(Actor actor, CmdPlatform platform) {
        return new Ctx(actor, Access.of(actor), platform, clock);
    }

    /** Runs {@code /dash <args...>} and returns the lines to show. */
    public List<Line> run(Actor actor, String[] words, CmdPlatform platform) {
        Ctx c = context(actor, platform);
        return run(c, words);
    }

    public List<Line> run(Ctx c, String[] words) {
        Out out = new Out();
        Args args = new Args(words);
        String first = args.at(0).toLowerCase(Locale.ROOT);
        try {
            if (!c.access.panelRunning() && !first.equals("help")) {
                // the hub still opens (players can report and read the panel address) but staff features are off
                if (!first.isEmpty() && !first.equals("hub")) {
                    Sub sub = find(first);
                    if (sub != null && !(sub instanceof PanelCmd)) {
                        out.add(c.ui.note(Ui.Level.ERROR, c.t("The panel is not running, so this is not available.")));
                        return out.lines();
                    }
                }
            }
            if (first.isEmpty() || first.equals("hub")) {
                if (!c.allowRead()) {
                    return limited(c);
                }
                HubCmd.render(c, HubData.load(c.access, c.actor), subs, out);
            } else if (first.equals("help")) {
                help(c, out);
            } else {
                Sub sub = find(first);
                if (sub == null) {
                    out.add(c.ui.note(Ui.Level.ERROR, c.t("Unknown command. Try /dash help")));
                    help(c, out);
                } else if (!sub.visible(c)) {
                    out.add(c.ui.note(Ui.Level.ERROR, c.t("You are not allowed to use /dash {0}.", sub.name())));
                } else if (!c.allowRead()) {
                    return limited(c);
                } else {
                    try (AutoCloseable scope = StaffNotifier.acting(c.actor.isPlayer() ? c.actor.name() : "")) {
                        sub.run(c, args.drop(1), out);
                    } catch (RuntimeException ex) {
                        throw ex;
                    } catch (Exception ex) {
                        throw new IllegalStateException(ex);
                    }
                }
            }
        } catch (RuntimeException | LinkageError ex) {
            out.add(c.ui.note(Ui.Level.ERROR, c.t("The command failed: {0}", ex.getClass().getSimpleName()
                    + (ex.getMessage() == null ? "" : " " + dash.cmd.Fmt.clip(ex.getMessage(), 80)))));
        }
        return out.lines();
    }

    private static List<Line> limited(Ctx c) {
        return List.of(c.ui.note(Ui.Level.WARN, c.t("Slow down a little and try again in a minute.")));
    }

    private void help(Ctx c, Out out) {
        out.addAll(c.ui.header(c.platform, c.t("Help")));
        out.add(c.ui.divider());
        out.add(c.ui.section(c.t("Commands")));
        out.add(entry(c, "hub", c.t("The home screen with everything that needs you"), "/dash"));
        for (Sub s : subs) {
            if (s.visible(c)) {
                out.add(entry(c, s.usage(), s.describe(c), "/dash " + s.name()));
            }
        }
        for (Line l : legacyHelp.apply(c)) {
            out.add(l);
        }
        out.add(c.ui.divider());
    }

    private static Line entry(Ctx c, String usage, String text, String command) {
        String typed = "/dash " + (usage.equals("hub") ? "" : usage);
        Line hover = Ui.hover(typed.trim(), text, c.t("Click to type {0}", command.trim() + "..."));
        Line l = Line.empty().text("  ", -1);
        l.interactive(typed.trim(), Palette.ACCENT_SOFT, false, false, hover, new Line.Click(Line.ClickKind.SUGGEST, command + (usage.equals("hub") ? "" : " ")));
        return l.text("  " + text, Palette.MUTED);
    }

    // ------------------------------------------------------------------ tab completion

    /**
     * Completions for the word being typed. {@code words} are the words after {@code /dash}; the last one is the (possibly
     * empty) word being typed. Only what the sender may use is offered, and the result is filtered by what is typed.
     */
    public List<String> complete(Actor actor, String[] words, CmdPlatform platform, List<String> legacyNames) {
        Ctx c = context(actor, platform);
        Args args = new Args(words);
        List<String> out = new ArrayList<>();
        if (args.size() <= 1) {
            out.add("help");
            for (Sub s : subs) {
                if (s.visible(c)) {
                    out.add(s.name());
                }
            }
            if (legacyNames != null) {
                out.addAll(legacyNames);
            }
        } else {
            Sub sub = find(args.at(0));
            if (sub != null && sub.visible(c)) {
                try {
                    out.addAll(sub.complete(c, args.drop(1)));
                } catch (RuntimeException ex) {
                    // a completion must never break typing
                }
            }
        }
        return filter(out, args.last());
    }

    /** The candidates that start with what is typed (case-insensitive), without duplicates, in order, at most 60. */
    public static List<String> filter(List<String> candidates, String typed) {
        String prefix = typed == null ? "" : typed.toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (String s : candidates) {
            if (s != null && !s.isEmpty() && s.toLowerCase(Locale.ROOT).startsWith(prefix) && !out.contains(s)) {
                out.add(s);
                if (out.size() >= 60) {
                    break;
                }
            }
        }
        return out;
    }
}
