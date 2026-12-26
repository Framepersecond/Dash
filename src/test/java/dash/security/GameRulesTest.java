package dash.security;

import dash.gamerules.GameRuleAccess;
import dash.gamerules.GameRuleCatalog;
import dash.web.GameRulesSection;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The gamerule editor: permissions (old per-rule rights under old and new rule names, the "all gamerules" right),
 * labels and categories, value validation, the change against a fake server and the settings card. Platform free,
 * identical in every project; called from the project's test main.
 */
public final class GameRulesTest {
    private static final String SUITE = "GameRulesTest";

    private GameRulesTest() {
    }

    public static void main(String[] args) {
        run();
    }

    public static void run() {
        catalog();
        change();
        section();
        System.out.println("GameRulesTest: all checks passed");
    }

    static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(SUITE + ": " + message);
        }
    }

    /** A fake server: per-world maps, one rule list. */
    static final class Fake implements GameRuleAccess {
        final boolean perWorld;
        final Map<String, Map<String, String>> values = new LinkedHashMap<>();
        final List<String> applied = new ArrayList<>();

        Fake(boolean perWorld, String... worlds) {
            this.perWorld = perWorld;
            for (String w : worlds) {
                Map<String, String> v = new LinkedHashMap<>();
                v.put("keep_inventory", "false");
                v.put("random_tick_speed", "3");
                v.put("players_sleeping_percentage", "100");
                v.put("mymod:magic", "true");
                values.put(w, v);
            }
        }

        @Override
        public List<String> worlds() {
            return new ArrayList<>(values.keySet());
        }

        @Override
        public boolean perWorld() {
            return perWorld;
        }

        @Override
        public List<Rule> rules(String world) {
            String w = values.containsKey(world) ? world : values.keySet().iterator().next();
            Map<String, String> v = values.get(w);
            List<Rule> out = new ArrayList<>();
            out.add(Rule.bool("keep_inventory", Boolean.parseBoolean(v.get("keep_inventory")), false, "minecraft:player"));
            out.add(Rule.integer("random_tick_speed", Integer.parseInt(v.get("random_tick_speed")), 3, "minecraft:updates", 0, Integer.MAX_VALUE));
            out.add(Rule.integer("players_sleeping_percentage", Integer.parseInt(v.get("players_sleeping_percentage")), 100, "", Integer.MIN_VALUE, Integer.MAX_VALUE));
            out.add(Rule.bool("mymod:magic", Boolean.parseBoolean(v.get("mymod:magic")), true, "mymod:fun"));
            return out;
        }

        @Override
        public String apply(String world, String key, String value) {
            applied.add(world + "|" + key + "|" + value);
            for (Map.Entry<String, Map<String, String>> e : values.entrySet()) {
                if (ALL_WORLDS.equals(world) || e.getKey().equals(world)) {
                    e.getValue().put(key, value);
                }
            }
            return null;
        }
    }

    private static void catalog() {
        check(GameRuleCatalog.normalize("minecraft:keep_inventory").equals("keepinventory"), "namespace and underscores removed");
        check(GameRuleCatalog.normalize("keepInventory").equals("keepinventory"), "camel case folded");
        check("dash.web.settings.gamerule.keep_inventory".equals(GameRuleCatalog.specificPermission("keep_inventory")), "new name keeps old right");
        check("dash.web.settings.gamerule.keep_inventory".equals(GameRuleCatalog.specificPermission("keepInventory")), "old name keeps old right");
        check("dash.web.settings.gamerule.daylight_cycle".equals(GameRuleCatalog.specificPermission("advance_time")), "renamed rule keeps old right");
        check(GameRuleCatalog.specificPermission("random_tick_speed") == null, "other rules have no own right");
        check(GameRuleCatalog.mayChange("advance_time", Set.of("dash.web.settings.gamerule.daylight_cycle")::contains), "old right works on 26.x name");
        check(!GameRuleCatalog.mayChange("random_tick_speed", Set.of("dash.web.settings.gamerule.daylight_cycle")::contains), "old right does not open other rules");
        check(GameRuleCatalog.mayChange("random_tick_speed", Set.of(GameRuleCatalog.ALL_PERMISSION)::contains), "all-gamerules right");
        check(GameRuleCatalog.mayChange("mymod:magic", Set.of("dash.web.settings.write")::contains), "settings.write covers everything");
        check(!GameRuleCatalog.mayChange("keep_inventory", Set.of("dash.web.settings.read")::contains), "read right cannot change");
        check(GameRuleCatalog.label("keep_inventory").equals("Keep inventory"), "label from snake case");
        check(GameRuleCatalog.label("doDaylightCycle").equals("Do daylight cycle"), "label from camel case");
        check(GameRuleCatalog.label("pvp").equals("PvP"), "PvP label");
        check(GameRuleCatalog.validKey("minecraft:keep_inventory") && GameRuleCatalog.validKey("keepInventory"), "valid keys");
        check(!GameRuleCatalog.validKey("keep inventory") && !GameRuleCatalog.validKey("<x>") && !GameRuleCatalog.validKey(""), "invalid keys");
        check(GameRuleCatalog.categoryOf(GameRuleAccess.Rule.bool("keepInventory", true, null, "")).equals("player"), "vanilla category fallback");
        check(GameRuleCatalog.categoryOf(GameRuleAccess.Rule.bool("x", true, null, "minecraft:mobs")).equals("mobs"), "platform category");
        check(GameRuleCatalog.categoryOf(GameRuleAccess.Rule.bool("x", true, null, "MOBS")).equals("mobs"), "legacy enum category");
        GameRuleAccess.Rule sleep = GameRuleAccess.Rule.integer("playersSleepingPercentage", 100, 100, "", Integer.MIN_VALUE, Integer.MAX_VALUE);
        check(GameRuleCatalog.validate(sleep, "50").equals("50"), "integer in bounds");
        check(GameRuleCatalog.validate(sleep, "101") == null, "known vanilla bound applies");
        check(GameRuleCatalog.validate(sleep, "-1") == null, "negative refused");
        check(GameRuleCatalog.validate(sleep, "1e3") == null && GameRuleCatalog.validate(sleep, "") == null, "not a number");
        GameRuleAccess.Rule fire = GameRuleAccess.Rule.integer("fire_spread_radius_around_player", 128, 128, "", -1, Integer.MAX_VALUE);
        check("-1".equals(GameRuleCatalog.validate(fire, "-1")), "platform bounds used");
        GameRuleAccess.Rule bool = GameRuleAccess.Rule.bool("keep_inventory", false, false, "");
        check("true".equals(GameRuleCatalog.validate(bool, "on")) && "false".equals(GameRuleCatalog.validate(bool, "FALSE")), "boolean forms");
        check(GameRuleCatalog.validate(bool, "yes please") == null, "bad boolean");
        List<GameRuleAccess.Rule> list = List.of(bool, GameRuleAccess.Rule.bool("advance_time", true, true, ""));
        check(GameRuleCatalog.find(list, "keepInventory") == bool, "old name finds new rule");
        check(GameRuleCatalog.find(list, "doDaylightCycle") != null && GameRuleCatalog.find(list, "doDaylightCycle").key().equals("advance_time"), "renamed rule found");
        check(GameRuleCatalog.find(list, "random_tick_speed") == null, "unknown rule");
        String[] perms = GameRuleCatalog.permissionsFor("random_tick_speed");
        check(perms.length == 2 && perms[0].equals(GameRuleCatalog.ALL_PERMISSION), "generic rights only");
    }

    private static void change() {
        Fake paper = new Fake(true, "world", "world_nether");
        GameRuleCatalog.Change ok = GameRuleCatalog.change(paper, "world_nether", "keep_inventory", "true");
        check(ok.ok() && paper.values.get("world_nether").get("keep_inventory").equals("true")
                && paper.values.get("world").get("keep_inventory").equals("false"), "one world changed");
        check(ok.auditDetail().contains("rule=keep_inventory") && ok.auditDetail().contains("world=world_nether"), "audit detail");
        GameRuleCatalog.Change all = GameRuleCatalog.change(paper, "", "random_tick_speed", "10");
        check(all.ok() && paper.values.get("world").get("random_tick_speed").equals("10")
                && paper.values.get("world_nether").get("random_tick_speed").equals("10"), "blank world = all worlds");
        check(!GameRuleCatalog.change(paper, "world_the_end", "keep_inventory", "true").ok(), "unknown world refused");
        check(!GameRuleCatalog.change(paper, "*", "not_a_rule", "true").ok(), "unknown rule refused");
        check(!GameRuleCatalog.change(paper, "*", "<script>", "true").ok(), "invalid key refused");
        int before = paper.applied.size();
        GameRuleCatalog.Change bad = GameRuleCatalog.change(paper, "*", "players_sleeping_percentage", "500");
        check(!bad.ok() && bad.message().contains("0 to 100") && paper.applied.size() == before, "out of bounds never reaches the server");
        check(!GameRuleCatalog.change(paper, "*", "keep_inventory", "maybe").ok(), "bad boolean refused");
        check(GameRuleCatalog.change(paper, "*", "keepInventory", "true").ok(), "old rule name still works");
        Fake mod = new Fake(false, "server");
        GameRuleCatalog.Change m = GameRuleCatalog.change(mod, "world", "mymod:magic", "false");
        check(m.ok() && mod.applied.get(0).startsWith("*|mymod:magic|false"), "server-wide platforms ignore the world");
        check(!GameRuleCatalog.change(new Fake(true), "*", "keep_inventory", "true").ok(), "no world loaded");
        check(!GameRuleCatalog.change(null, "*", "keep_inventory", "true").ok(), "no platform");
    }

    private static void section() {
        Fake paper = new Fake(true, "world", "w\"<x>");
        String html = GameRulesSection.render(paper, null, Set.of("dash.web.settings.gamerule.keep_inventory")::contains);
        check(html.contains("data-gamerules") && html.contains("Keep inventory") && html.contains("random_tick_speed"), "rules listed");
        check(html.contains("name=\"" + GameRulesSection.WORLD_PARAM + "\""), "world selector shown for several worlds");
        check(!html.contains("w\"<x>") && html.contains("w&quot;&lt;x&gt;"), "world names escaped");
        int forms = html.split("value=\"gamerule\"", -1).length - 1;
        check(forms == 1, "only the permitted rule is editable: " + forms);
        check(html.contains("max=\"100\""), "known bounds on number input");
        check(html.contains("Player") && html.contains("World updates"), "category headers");
        check(html.indexOf("Player") < html.indexOf("World updates"), "category order");
        String all = GameRulesSection.render(paper, null, Set.of("dash.web.settings.write")::contains);
        check(all.split("value=\"gamerule\"", -1).length - 1 == 4, "settings.write edits everything");
        check(GameRulesSection.selectedWorld(paper, "nope").equals("world"), "unknown world falls back to default");
        check(GameRulesSection.selectedWorld(paper, "*").equals("*"), "all worlds selectable");
        String mod = GameRulesSection.render(new Fake(false, "server"), "world", Set.of("dash.web.settings.write")::contains);
        check(!mod.contains("name=\"" + GameRulesSection.WORLD_PARAM + "\"") && mod.contains("whole server"), "no selector on server-wide platforms");
        String empty = GameRulesSection.render(new Fake(true), null, s -> true);
        check(empty.contains("No world is loaded yet."), "empty state");
        String none = GameRulesSection.render(paper, null, s -> false);
        check(!none.contains("value=\"gamerule\"") && none.contains("disabled"), "read only without rights");
    }
}
