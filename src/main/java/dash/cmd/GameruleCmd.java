package dash.cmd;

import dash.cmd.Ui.Level;
import dash.cmd.Ui.Role;
import dash.gamerules.GameRuleAccess;
import dash.gamerules.GameRuleAccess.Rule;
import dash.gamerules.GameRuleCatalog;
import dash.gamerules.PlatformGameRules;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * {@code /dash gamerule}: the gamerule card of the panel's settings in chat. Reading needs the settings page right, changing a
 * rule needs the same rights the panel asks for that rule (the per-rule right, the all-gamerules right or settings write).
 * The change is {@link GameRuleCatalog#change}, the code behind the panel's form; the audit entry is the panel's
 * {@code SETTING_CHANGE}.
 */
public final class GameruleCmd implements Sub {
    static final int PAGE_SIZE = 7;

    @Override
    public String name() {
        return "gamerule";
    }

    @Override
    public List<String> aliases() {
        return List.of("gamerules");
    }

    /**
     * The gamerules of this platform, or null. A platform class that cannot be loaded (the unit tests run without the game
     * classes) counts as "no gamerules" instead of breaking the whole hub.
     */
    private static GameRuleAccess access() {
        try {
            return PlatformGameRules.get();
        } catch (LinkageError ex) {
            return null;
        }
    }

    @Override
    public boolean visible(Ctx c) {
        return access() != null
                && c.access.canAny(Perm.SETTINGS_READ, GameRuleCatalog.ALL_PERMISSION, GameRuleCatalog.SETTINGS_WRITE);
    }

    @Override
    public String describe(Ctx c) {
        return c.t("Read and change gamerules");
    }

    @Override
    public String usage() {
        return "gamerule [category|<rule> [value] [world]]";
    }

    @Override
    public Line hubButton(Ctx c) {
        return c.ui.button(c.t("Gamerules"), Role.SECONDARY, "/dash gamerule", c.t("Gamerules"), c.t("Look at the rules and change the ones you may."));
    }

    @Override
    public void run(Ctx c, Args args, Out out) {
        GameRuleAccess access = access();
        if (access == null || access.worlds().isEmpty()) {
            out.add(c.ui.note(Level.WARN, c.t("Gamerules are not available right now.")));
            return;
        }
        String first = args.at(0);
        if (first.isBlank()) {
            categories(c, out, access);
            return;
        }
        List<Rule> rules = access.rules(access.worlds().get(0));
        Rule rule = GameRuleCatalog.find(rules, first);
        if (rule != null) {
            if (args.has(1)) {
                change(c, out, access, rule, args.at(1), args.at(2));
            } else {
                detail(c, out, rule);
            }
            return;
        }
        String category = first.toLowerCase(Locale.ROOT);
        boolean numeric = category.chars().allMatch(Character::isDigit);
        if (numeric) {
            out.add(c.ui.note(Level.ERROR, c.t("Unknown gamerule {0}.", first)));
            return;
        }
        List<Rule> inCategory = new ArrayList<>();
        for (Rule r : rules) {
            if (GameRuleCatalog.categoryOf(r).equals(category)) {
                inCategory.add(r);
            }
        }
        if (inCategory.isEmpty()) {
            out.add(c.ui.note(Level.ERROR, c.t("Unknown gamerule or category {0}.", first)));
            return;
        }
        inCategory.sort((a, b) -> a.key().compareToIgnoreCase(b.key()));
        category(c, out, category, inCategory, Pager.parsePage(args.at(1)));
    }

    private void categories(Ctx c, Out out, GameRuleAccess access) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (Rule r : access.rules(access.worlds().get(0))) {
            counts.merge(GameRuleCatalog.categoryOf(r), 1, Integer::sum);
        }
        List<String> ids = new ArrayList<>(counts.keySet());
        ids.sort((a, b) -> Integer.compare(GameRuleCatalog.categoryRank(a), GameRuleCatalog.categoryRank(b)));
        out.add(c.ui.divider());
        out.add(c.ui.title(c.t("Gamerules")));
        if (access.perWorld() && access.worlds().size() > 1) {
            out.add(c.ui.hint(c.t("A change applies to every world unless you name one: /dash gamerule <rule> <value> <world>")));
        }
        for (String id : ids) {
            Line l = Line.empty().text("  ", -1);
            l.add(c.ui.button(GameRuleCatalog.categoryLabel(id), Role.PRIMARY, "/dash gamerule " + id, GameRuleCatalog.categoryLabel(id),
                    c.t("{0} rules", counts.get(id))));
            l.text("  " + counts.get(id), Palette.FAINT);
            out.add(l);
        }
        out.add(c.ui.back("/dash", c.t("Hub")));
    }

    private void category(Ctx c, Out out, String id, List<Rule> rules, int page) {
        Pager<Rule> pager = new Pager<>(rules, PAGE_SIZE, page);
        out.add(c.ui.divider());
        out.add(c.ui.title(GameRuleCatalog.categoryLabel(id)).text("  (" + pager.total() + ")", Palette.MUTED));
        for (Rule r : pager.slice()) {
            boolean may = GameRuleCatalog.mayChange(r.key(), c.access::can);
            Line l = Line.empty().add(c.ui.bullet(r.value().equals(r.defaultValue()) ? Palette.FAINT : Palette.WARN));
            l.add(c.ui.clickable(GameRuleCatalog.label(r.key()), Palette.TEXT, "/dash gamerule " + r.key(), GameRuleCatalog.label(r.key()),
                    describe(c, r)));
            l.text("  ", -1).bold(r.value(), valueColor(r));
            if (may) {
                if (r.type() == GameRuleAccess.Type.BOOLEAN) {
                    boolean on = "true".equals(r.value());
                    l.text("  ", -1).add(c.ui.button(on ? c.t("Turn off") : c.t("Turn on"), on ? Role.WARN : Role.SUCCESS,
                            "/dash gamerule " + r.key() + (on ? " false" : " true"), GameRuleCatalog.label(r.key()), describe(c, r)));
                } else {
                    l.text("  ", -1).add(c.ui.suggest(c.t("Set"), Role.SECONDARY, "/dash gamerule " + r.key() + " ",
                            GameRuleCatalog.label(r.key()), c.t("Type a whole number after the rule.")));
                }
            }
            out.add(l);
        }
        Line footer = c.ui.pager(pager, "/dash gamerule " + id);
        if (!footer.isEmpty()) {
            out.add(footer);
        }
        out.add(c.ui.back("/dash gamerule", c.t("Gamerules")));
    }

    private void detail(Ctx c, Out out, Rule r) {
        boolean may = GameRuleCatalog.mayChange(r.key(), c.access::can);
        out.add(c.ui.divider());
        out.add(c.ui.title(GameRuleCatalog.label(r.key())).text("  " + r.key(), Palette.FAINT));
        String description = GameRuleCatalog.description(r.key());
        if (!description.isBlank()) {
            out.add(c.ui.hint(c.t(description)));
        }
        out.add(c.ui.kv(c.t("Value"), r.value() + (r.differs() ? " (" + c.t("differs between worlds") + ")" : ""), valueColor(r)));
        out.add(c.ui.kv(c.t("Default"), r.defaultValue().isBlank() ? "-" : r.defaultValue(), Palette.MUTED));
        if (r.type() == GameRuleAccess.Type.INTEGER) {
            long[] b = GameRuleCatalog.boundsOf(r);
            out.add(c.ui.kv(c.t("Allowed"), b[0] + " .. " + b[1], Palette.MUTED));
        }
        Line actions = Line.empty().text("  ", -1);
        if (may && r.type() == GameRuleAccess.Type.BOOLEAN) {
            actions.add(c.ui.button("true", "true".equals(r.value()) ? Role.NEUTRAL : Role.SUCCESS, "/dash gamerule " + r.key() + " true", r.key(), null));
            actions.text(" ", -1).add(c.ui.button("false", "false".equals(r.value()) ? Role.NEUTRAL : Role.WARN, "/dash gamerule " + r.key() + " false", r.key(), null));
        } else if (may) {
            actions.add(c.ui.suggest(c.t("Set"), Role.PRIMARY, "/dash gamerule " + r.key() + " ", r.key(), c.t("Type a whole number after the rule.")));
        } else {
            actions.text(c.t("You may read this rule but not change it."), Palette.FAINT);
        }
        out.add(actions);
        out.add(c.ui.back("/dash gamerule " + GameRuleCatalog.categoryOf(r), c.t("Category")));
    }

    private void change(Ctx c, Out out, GameRuleAccess access, Rule rule, String value, String world) {
        if (!GameRuleCatalog.mayChange(rule.key(), c.access::can)) {
            c.access.audit("ACCESS_DENIED", "action=gamerule rule=" + rule.key());
            out.add(c.ui.note(Level.ERROR, c.t("You are not allowed to change this gamerule.")));
            return;
        }
        if (!c.allowChange()) {
            out.add(c.ui.note(Level.WARN, c.t("Slow down a little and try again in a minute.")));
            return;
        }
        String scope = world.isBlank() || world.equalsIgnoreCase("all") ? "" : world;
        GameRuleCatalog.Change result = GameRuleCatalog.change(access, scope, rule.key(), value);
        if (!result.ok()) {
            out.add(c.ui.note(Level.ERROR, c.t(result.message())));
            return;
        }
        c.access.audit("SETTING_CHANGE", "gamerule = " + result.auditDetail());
        out.add(c.ui.note(Level.OK, c.t("{0} is now {1}.", GameRuleCatalog.label(rule.key()), value.toLowerCase(Locale.ROOT))));
        out.add(c.ui.back("/dash gamerule " + GameRuleCatalog.categoryOf(rule), c.t("Category")));
    }

    private static String describe(Ctx c, Rule r) {
        String d = GameRuleCatalog.description(r.key());
        return (d.isBlank() ? "" : c.t(d) + " ") + c.t("Default: {0}", r.defaultValue().isBlank() ? "-" : r.defaultValue());
    }

    private static int valueColor(Rule r) {
        if (r.type() == GameRuleAccess.Type.BOOLEAN) {
            return "true".equals(r.value()) ? Palette.OK : Palette.MUTED;
        }
        return Palette.TEXT;
    }

    @Override
    public List<String> complete(Ctx c, Args args) {
        GameRuleAccess access = access();
        if (access == null || access.worlds().isEmpty()) {
            return List.of();
        }
        List<Rule> rules = access.rules(access.worlds().get(0));
        if (args.size() <= 1) {
            List<String> out = new ArrayList<>();
            for (Rule r : rules) {
                if (GameRuleCatalog.mayChange(r.key(), c.access::can) || c.access.can(Perm.SETTINGS_READ)) {
                    out.add(r.key());
                }
            }
            return out;
        }
        Rule rule = GameRuleCatalog.find(rules, args.at(0));
        if (rule == null || !GameRuleCatalog.mayChange(rule.key(), c.access::can)) {
            return List.of();
        }
        if (args.size() == 2) {
            return rule.type() == GameRuleAccess.Type.BOOLEAN ? List.of("true", "false") : List.of(rule.value());
        }
        if (args.size() == 3 && access.perWorld()) {
            List<String> out = new ArrayList<>(access.worlds());
            out.add("all");
            return out;
        }
        return List.of();
    }
}
