package dash.web;

import dash.gamerules.GameRuleAccess;
import dash.gamerules.GameRuleCatalog;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * The "Gamerules" card of the settings page: every gamerule the running server reports (boolean switches, number
 * fields for integer rules), grouped by category, searchable, with a world selector where worlds have their own rules.
 * Platform free; the settings pages of all projects call {@link #render}.
 */
public final class GameRulesSection {
    /** Query parameter of the settings page that selects the world. */
    public static final String WORLD_PARAM = "gr_world";

    private GameRulesSection() {
    }

    /** The world the page shows: the requested one when it exists, "all worlds", else the default world. */
    public static String selectedWorld(GameRuleAccess access, String requested) {
        List<String> worlds = access == null ? List.of() : access.worlds();
        if (worlds.isEmpty()) {
            return "";
        }
        if (!access.perWorld()) {
            return GameRuleAccess.ALL_WORLDS;
        }
        if (requested != null && (GameRuleAccess.ALL_WORLDS.equals(requested) || worlds.contains(requested))) {
            return requested;
        }
        return worlds.get(0);
    }

    public static String render(GameRuleAccess access, String requestedWorld, Predicate<String> can) {
        StringBuilder html = new StringBuilder(24_000);
        html.append("<section id=\"gamerules\" data-gamerules style=\"break-inside:avoid;margin-bottom:16px;background:var(--scl);border-radius:32px;padding:20px 8px 8px\">")
                .append("<div style=\"display:flex;align-items:center;gap:10px;padding:0 12px 8px\"><span class=\"material-symbols-rounded\" style=\"color:var(--p)\">rule</span><span style=\"font-size:16px;font-weight:600;flex:1\">Gamerules</span></div>");
        List<String> worlds;
        List<GameRuleAccess.Rule> rules;
        try {
            worlds = access == null ? List.of() : access.worlds();
            String world = selectedWorld(access, requestedWorld);
            rules = worlds.isEmpty() ? List.of() : access.rules(world);
        } catch (RuntimeException ex) {
            worlds = List.of();
            rules = List.of();
        }
        if (worlds.isEmpty() || rules.isEmpty()) {
            html.append("<div style=\"padding:12px;color:var(--onv)\">No world is loaded yet.</div></section>");
            return html.toString();
        }
        String world = selectedWorld(access, requestedWorld);
        String returnTo = "/settings" + (access.perWorld() && requestedWorld != null && !requestedWorld.isBlank()
                ? "?" + WORLD_PARAM + "=" + URLEncoder.encode(world, StandardCharsets.UTF_8) : "");

        html.append("<div style=\"display:flex;flex-direction:column;gap:12px;padding:0 12px 12px\">");
        if (access.perWorld() && worlds.size() > 1) {
            StringBuilder options = new StringBuilder();
            options.append("<option value=\"*\"").append(GameRuleAccess.ALL_WORLDS.equals(world) ? " selected" : "").append(">All worlds</option>");
            for (String w : worlds) {
                options.append("<option value=\"").append(M3.esc(w)).append("\"").append(w.equals(world) ? " selected" : "")
                        .append(" translate=\"no\">").append(M3.esc(w)).append("</option>");
            }
            html.append("<form method=\"get\" action=\"/settings\" data-gr-world-form style=\"margin:0\">")
                    .append(M3.field("World", "<select name=\"" + WORLD_PARAM + "\" data-gr-world>" + options + "</select>", null))
                    .append("<noscript><button type=\"submit\">Show</button></noscript></form>");
        }
        html.append("<div style=\"font-size:12px;color:var(--onv);text-wrap:pretty\">")
                .append(!access.perWorld() ? "Gamerules apply to the whole server."
                        : GameRuleAccess.ALL_WORLDS.equals(world) ? "Changes apply to every world. Values shown are from the default world."
                        : "Changes apply to the selected world only.")
                .append("</div>");
        html.append("<label style=\"display:flex;align-items:center;gap:8px;height:48px;padding:0 16px;border-radius:24px;background:var(--sch);box-sizing:border-box\"><span class=\"material-symbols-rounded\" style=\"color:var(--onv)\">search</span>")
                .append("<input type=\"search\" data-gr-search aria-label=\"Search gamerules\" placeholder=\"Search gamerules\" autocomplete=\"off\" style=\"flex:1;min-width:0;border:0;background:none;outline:none;color:var(--on);font-size:14px;padding:0;height:auto;box-shadow:none\"></label>")
                .append("</div>");

        Map<String, List<GameRuleAccess.Rule>> groups = new LinkedHashMap<>();
        List<GameRuleAccess.Rule> sorted = new ArrayList<>(rules);
        sorted.sort(Comparator.comparingInt((GameRuleAccess.Rule r) -> GameRuleCatalog.categoryRank(GameRuleCatalog.categoryOf(r)))
                .thenComparing(GameRuleCatalog::categoryOf)
                .thenComparing(r -> GameRuleCatalog.label(r.key())));
        for (GameRuleAccess.Rule rule : sorted) {
            groups.computeIfAbsent(GameRuleCatalog.categoryOf(rule), k -> new ArrayList<>()).add(rule);
        }
        html.append("<div data-gr-list style=\"max-height:560px;overflow:auto;padding:0 0 4px\">");
        for (Map.Entry<String, List<GameRuleAccess.Rule>> group : groups.entrySet()) {
            html.append("<div data-gr-group><div style=\"padding:12px 12px 4px;font-size:12px;font-weight:700;letter-spacing:.4px;color:var(--p);text-transform:uppercase\">")
                    .append(M3.esc(GameRuleCatalog.categoryLabel(group.getKey()))).append("</div>");
            for (GameRuleAccess.Rule rule : group.getValue()) {
                html.append(row(rule, world, returnTo, GameRuleCatalog.mayChange(rule.key(), can)));
            }
            html.append("</div>");
        }
        html.append("<div data-gr-none hidden style=\"padding:12px;color:var(--onv)\">No gamerule matches the search.</div></div>");
        html.append(SCRIPT).append("</section>");
        return html.toString();
    }

    private static String row(GameRuleAccess.Rule rule, String world, String returnTo, boolean canChange) {
        String label = GameRuleCatalog.label(rule.key());
        String description = GameRuleCatalog.description(rule.key());
        StringBuilder html = new StringBuilder(900);
        html.append("<div data-gr-row data-gr-text=\"").append(M3.esc((rule.key() + " " + label + " " + description).toLowerCase(java.util.Locale.ROOT)))
                .append("\" style=\"display:flex;align-items:center;gap:12px;padding:10px 12px;border-radius:20px;flex-wrap:wrap\" style-hover=\"background:var(--sch)\">")
                .append("<div style=\"flex:1 1 160px;min-width:0\"><div style=\"font-size:14px;font-weight:500\">").append(M3.esc(label)).append("</div>")
                .append("<div translate=\"no\" data-i18n-skip style=\"font:12px 'JetBrains Mono',monospace;color:var(--onv);overflow-wrap:anywhere\">").append(M3.esc(rule.key())).append("</div>");
        if (!description.isEmpty()) {
            html.append("<div style=\"font-size:12px;color:var(--onv)\">").append(M3.esc(description)).append("</div>");
        }
        html.append("</div>");
        if (rule.differs()) {
            html.append(M3.chip("Differs per world", "warn"));
        }
        if (rule.type() == GameRuleAccess.Type.BOOLEAN) {
            boolean on = "true".equals(rule.value());
            if (canChange) {
                html.append(M3.actionForm("gamerule", "data-toast=\"Gamerule updated\"",
                        M3.switchButton(on, "Toggle " + label, "data-m3-nobusy", true),
                        "rule", rule.key(), "world", world, "value", String.valueOf(!on), "return_to", returnTo));
            } else {
                html.append(M3.switchButton(on, label, "disabled", false));
            }
        } else {
            long[] b = GameRuleCatalog.boundsOf(rule);
            String input = "<input type=\"number\" name=\"value\" step=\"1\" min=\"" + b[0] + "\" max=\"" + b[1] + "\" value=\"" + M3.esc(rule.value())
                    + "\" aria-label=\"" + M3.esc(label) + "\" required" + (canChange ? "" : " disabled")
                    + " style=\"width:112px;height:40px;box-sizing:border-box;border-radius:12px;border:1px solid var(--ol);background:transparent;color:var(--on);padding:0 12px;font:14px 'JetBrains Mono',monospace;outline:none\" style-focus=\"border:2px solid var(--p);padding:0 11px\">";
            if (canChange) {
                html.append(M3.actionForm("gamerule", "data-toast=\"Gamerule updated\" style=\"display:flex;align-items:center;gap:4px\"",
                        input + "<button type=\"submit\" aria-label=\"Save " + M3.esc(label) + "\" title=\"Save\" style=\"width:40px;height:40px;border-radius:20px;border:0;background:transparent;color:var(--p);display:grid;place-items:center;cursor:pointer\" style-hover=\"background:var(--sch)\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">check</span></button>",
                        "rule", rule.key(), "world", world, "return_to", returnTo));
            } else {
                html.append(input);
            }
        }
        html.append("</div>");
        return html.toString();
    }

    /** Search filter and world selector; bound once per card (the SPA may run the page scripts again). */
    private static final String SCRIPT = "<script>(function(){var cards=document.querySelectorAll('[data-gamerules]');"
            + "[].forEach.call(cards,function(card){if(card.__grBound)return;card.__grBound=1;"
            + "var q=card.querySelector('[data-gr-search]'),none=card.querySelector('[data-gr-none]'),sel=card.querySelector('[data-gr-world]');"
            + "if(sel){sel.addEventListener('change',function(){var f=sel.form;if(f.requestSubmit)f.requestSubmit();else f.submit();});}"
            + "if(!q)return;q.addEventListener('input',function(){var t=q.value.trim().toLowerCase(),any=false;"
            + "[].forEach.call(card.querySelectorAll('[data-gr-group]'),function(g){var shown=0;"
            + "[].forEach.call(g.querySelectorAll('[data-gr-row]'),function(r){var ok=!t||r.getAttribute('data-gr-text').indexOf(t)>=0;r.style.display=ok?'':'none';if(ok)shown++;});"
            + "g.style.display=shown?'':'none';if(shown)any=true;});if(none)none.hidden=any;});});})();</script>";
}
