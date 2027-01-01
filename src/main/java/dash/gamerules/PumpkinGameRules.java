package dash.gamerules;

import dash.pumpkin.Pumpkin;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Gamerules of a Pumpkin server: one set for all worlds, read and written through its management interface. */
final class PumpkinGameRules implements GameRuleAccess {
    static final PumpkinGameRules INSTANCE = new PumpkinGameRules();

    @Override
    public List<String> worlds() {
        return List.of("world");
    }

    @Override
    public boolean perWorld() {
        return false;
    }

    @Override
    public List<Rule> rules(String world) {
        List<Rule> out = new ArrayList<>();
        try {
            for (Pumpkin.Rule rule : Pumpkin.rules()) {
                out.add(rule.integer() ? Rule.integer(rule.key(), Integer.parseInt(rule.value()), null, "", Integer.MIN_VALUE, Integer.MAX_VALUE)
                        : Rule.bool(rule.key(), "true".equals(rule.value()), null, ""));
            }
        } catch (IOException | NumberFormatException ex) {
            // not connected: the page shows a notice, the list stays empty
        }
        return out;
    }

    @Override
    public String apply(String world, String key, String value) {
        return Pumpkin.rule(key, value);
    }
}
