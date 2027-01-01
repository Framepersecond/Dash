package dash.modules;

import dash.cmd.Access;
import dash.cmd.Actor;
import dash.cmd.Perm;
import dash.cmd.Tr;
import dash.maintenance.MaintenanceEngine;
import dash.maintenance.MaintenanceModule;
import dash.modules.ModuleExpr.Problem;
import dash.restart.RestartEngine;
import dash.restart.RestartModule;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * The step {@code dash}: a player starts something in Dash. It is always done as this player, with the rights of the Dash
 * account that is linked to them; neither the module nor being an operator adds a right. The list of actions is fixed.
 */
final class ModuleDash {
    /** Action → the Dash permission it needs (the one of the panel page); empty: everyone. */
    static final Map<String, String> ACTIONS = new LinkedHashMap<>();

    static {
        ACTIONS.put("maintenance", MaintenanceModule.WRITE);
        ACTIONS.put("restart", RestartModule.WRITE);
        ACTIONS.put("backup", Perm.BACKUPS_CREATE);
        ACTIONS.put("announce", Perm.CHAT_SEND);
        ACTIONS.put("switch", Perm.SWITCHES);
        ACTIONS.put("kick", Perm.PLAYERS_KICK);
        ACTIONS.put("ticket", "");
    }

    /** Texts for players, see {@code web/i18n/ingame}. */
    static final List<String> TEXTS = List.of("This needs a Dash account that is linked to your Minecraft name.", "Your Dash account may not do this.",
            "This is not available right now.", "Write on, off or nothing.");

    private ModuleDash() {
    }

    static String action(String line) {
        String word = line.trim().split("\\s+", 2)[0].toLowerCase(Locale.ROOT);
        if (!ACTIONS.containsKey(word)) {
            throw new Problem("'dash' knows " + String.join(", ", ACTIONS.keySet()) + ", not '" + ModuleExpr.shorten(word) + "'");
        }
        return word;
    }

    /** Does it, or tells the player why not. False: it was refused, and the module should stop here. */
    static boolean run(ModulePlatform platform, UUID player, String line) {
        String action = action(line);
        String[] parts = line.trim().split("\\s+", 2);
        String rest = parts.length < 2 ? "" : parts[1].trim();
        String language = ModuleExpr.text(platform.property(player, "language"));
        Tr tr = Tr.of(language);
        Access access = Access.of(Actor.player(ModuleExpr.text(platform.property(player, "name")), player.toString(), false, language));
        String needed = ACTIONS.get(action);
        if (!needed.isEmpty() && !access.can(needed)) {
            if (access.linked()) {
                access.audit("ACCESS_DENIED", "action=module_" + action + " required=" + needed);
            }
            return say(platform, player, false, tr.t(!access.panelRunning() ? TEXTS.get(2) : access.linked() ? TEXTS.get(1) : TEXTS.get(0)));
        }
        switch (action) {
            case "maintenance" -> {
                MaintenanceEngine e = MaintenanceEngine.Holder.current();
                if (e == null) {
                    return say(platform, player, false, tr.t(TEXTS.get(2)));
                }
                String[] words = rest.split("\\s+", 2);
                String to = words[0].toLowerCase(Locale.ROOT);
                if (!List.of("", "toggle", "on", "off").contains(to)) {
                    return say(platform, player, false, tr.t(TEXTS.get(3)));
                }
                boolean on = to.equals("on") || !to.equals("off") && !e.active();
                MaintenanceEngine.Result r = on ? e.on(access.actorName(), null, words.length > 1 ? words[1] : "") : e.off(access.actorName());
                return say(platform, player, r.ok(), tr.t(r.message()));
            }
            case "restart" -> {
                RestartEngine e = RestartEngine.Holder.current();
                if (e == null) {
                    return say(platform, player, false, tr.t(TEXTS.get(2)));
                }
                String[] words = rest.split("\\s+", 2);
                boolean timed = words[0].matches("\\d{1,5}");
                RestartEngine.Result r = List.of("cancel", "off", "stop").contains(words[0].toLowerCase(Locale.ROOT)) ? e.cancel(access.actorName())
                        : e.startNow(access.actorName(), timed ? Long.parseLong(words[0]) : e.settings().nowSeconds(), timed ? words.length > 1 ? words[1] : "" : rest);
                return say(platform, player, r.ok(), tr.t(r.message()));
            }
            default -> {
                // /dash checks the right again, answers in the player's language and writes the audit log
                platform.perform(player, ("dash " + action + " " + (action.equals("backup") ? "now" : rest)).trim());
                return true;
            }
        }
    }

    private static boolean say(ModulePlatform platform, UUID player, boolean ok, String text) {
        platform.tell(player, (ok ? "\u00A7a" : "\u00A7c") + text);
        return ok;
    }
}
