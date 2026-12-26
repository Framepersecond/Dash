package dash.cmd;

import dash.cmd.Ui.Level;
import dash.cmd.Ui.Role;
import dash.switches.CustomSwitchesModule;
import dash.switches.SwitchStore;
import dash.switches.SwitchStore.Switch;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * {@code /dash switch}: the custom switches of the panel. The list shows the switches the sender's panel account may use (the
 * same per-switch permission as the panel); turning one on or off is the panel's own {@code switches_toggle} action, so the
 * switch's commands, its rate limit and its audit entries are the same as for the web button. Nothing here runs a console
 * command of its own.
 */
public final class SwitchCmd implements Sub {

    @Override
    public String name() {
        return "switch";
    }

    @Override
    public List<String> aliases() {
        return List.of("switches");
    }

    @Override
    public boolean visible(Ctx c) {
        return c.access.can(Perm.SWITCHES) && Svc.module(CustomSwitchesModule.ID, CustomSwitchesModule.class).isPresent();
    }

    @Override
    public String describe(Ctx c) {
        return c.t("Custom switches: turn them on or off");
    }

    @Override
    public String usage() {
        return "switch [list|<name> [on|off|toggle]]";
    }

    @Override
    public Line hubButton(Ctx c) {
        return c.ui.button(c.t("Switches"), Role.SECONDARY, "/dash switch", c.t("Custom switches"), c.t("Turn the switches of the panel on or off."));
    }

    /** The switches this sender may use. */
    static List<Switch> usable(Ctx c) {
        List<Switch> out = new ArrayList<>();
        CustomSwitchesModule module = Svc.module(CustomSwitchesModule.ID, CustomSwitchesModule.class).orElse(null);
        if (module == null || module.store() == null) {
            return out;
        }
        for (Switch s : module.store().list()) {
            if (s.permission().isEmpty() || c.access.can(s.permission())) {
                out.add(s);
            }
        }
        return out;
    }

    /** The switch with this label (or "#id", or the only label starting with the given 3+ letters); null when none. Labels are compared without case and with spaces as dashes. */
    static Switch find(List<Switch> switches, String name) {
        String wanted = key(name);
        if (wanted.isEmpty()) {
            return null;
        }
        for (Switch s : switches) {
            if (key(s.label()).equals(wanted) || ("#" + s.id()).equals(wanted)) {
                return s;
            }
        }
        // a prefix of at least three letters is enough when exactly one switch starts with it
        Switch only = null;
        if (wanted.length() >= 3) {
            for (Switch s : switches) {
                if (key(s.label()).startsWith(wanted)) {
                    if (only != null) {
                        return null;
                    }
                    only = s;
                }
            }
        }
        return only;
    }

    /** The form of a label that can be typed as one word: lower case, spaces as dashes. */
    public static String key(String label) {
        return label == null ? "" : label.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", "-");
    }

    @Override
    public void run(Ctx c, Args args, Out out) {
        String first = args.at(0);
        if (first.isBlank() || first.equalsIgnoreCase("list")) {
            list(c, out);
            return;
        }
        String mode = args.at(1).toLowerCase(Locale.ROOT);
        if (!mode.isEmpty() && !List.of("on", "off", "toggle").contains(mode)) {
            out.add(c.ui.note(Level.ERROR, c.t("Use on, off or toggle: /dash switch <name> [on|off|toggle]")));
            return;
        }
        Switch sw = find(usable(c), first);
        if (sw == null) {
            out.add(c.ui.note(Level.ERROR, c.t("No switch named {0} that you may use.", first)));
            return;
        }
        if (!c.allowChange()) {
            out.add(c.ui.note(Level.WARN, c.t("Slow down a little and try again in a minute.")));
            return;
        }
        String on = mode.equals("on") ? "true" : mode.equals("off") ? "false" : "toggle";
        Svc.ActionOutcome result = Svc.runAction(c.access, "switches_toggle", Map.of("id", String.valueOf(sw.id()), "on", on));
        out.add(c.ui.note(result.ok() ? Level.OK : Level.ERROR, c.t(result.message())));
        if (result.ok()) {
            Switch now = freshState(c, sw);
            out.add(c.ui.kv(sw.label(), now.on() ? c.t("on") : c.t("off"), now.on() ? Palette.OK : Palette.MUTED));
        }
        out.add(c.ui.back("/dash switch", c.t("Switches")));
    }

    private static Switch freshState(Ctx c, Switch old) {
        CustomSwitchesModule module = Svc.module(CustomSwitchesModule.ID, CustomSwitchesModule.class).orElse(null);
        if (module == null || module.store() == null) {
            return old;
        }
        return module.store().find(old.id()).orElse(old);
    }

    private void list(Ctx c, Out out) {
        List<Switch> all = usable(c);
        out.add(c.ui.divider());
        out.add(c.ui.title(c.t("Custom switches")).text("  (" + all.size() + ")", Palette.MUTED));
        if (all.isEmpty()) {
            out.add(c.ui.hint(c.t("No switches that you may use. They are made in the panel.")));
        }
        for (Switch s : all) {
            Line l = Line.empty().add(c.ui.bullet(s.on() ? Palette.OK : Palette.FAINT)).bold(s.label(), Palette.TEXT);
            l.text("  ", -1).text(s.on() ? c.t("on") : c.t("off"), s.on() ? Palette.OK : Palette.MUTED);
            l.text("  ", -1).add(c.ui.button(s.on() ? c.t("Turn off") : c.t("Turn on"), s.on() ? Role.WARN : Role.SUCCESS,
                    "/dash switch " + key(s.label()) + (s.on() ? " off" : " on"), s.label(),
                    s.description().isBlank() ? c.t("Runs the commands saved for this switch.") : Fmt.clip(s.description(), 160)));
            out.add(l);
            if (!s.description().isBlank()) {
                out.add(Line.empty().text("    " + Fmt.clip(s.description(), 70), Palette.FAINT));
            }
        }
        out.add(c.ui.back("/dash", c.t("Hub")));
    }

    @Override
    public List<String> complete(Ctx c, Args args) {
        if (args.size() <= 1) {
            List<String> names = new ArrayList<>();
            for (Switch s : usable(c)) {
                names.add(key(s.label()));
            }
            return names;
        }
        return args.size() == 2 ? List.of("on", "off", "toggle") : List.of();
    }
}
