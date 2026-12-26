package dash.web;

import dash.adm.SecUi;

import java.util.Map;

/** Replay-safe reason challenge for guarded actions that intentionally use full-page submission (M3 dialog surface). */
public final class GuardrailChallengePage {
    private GuardrailChallengePage() {
    }

    public static String render(String message, Map<String, String> parameters) {
        StringBuilder hidden = new StringBuilder();
        if (parameters != null) {
            parameters.entrySet().stream()
                    .filter(entry -> entry.getKey() != null && !entry.getKey().isBlank())
                    .filter(entry -> !"reason".equalsIgnoreCase(entry.getKey()))
                    .filter(entry -> !"password".equalsIgnoreCase(entry.getKey()))
                    .sorted(Map.Entry.comparingByKey())
                    .forEach(entry -> hidden.append("<input type='hidden' name='")
                            .append(esc(entry.getKey())).append("' value='")
                            .append(esc(entry.getValue())).append("'>"));
        }
        String returnTo = parameters == null ? "/" : safeReturn(parameters.get("return_to"));
        String content = SecUi.open("guardrail") + "<div class=\"sx-gr\"><section role=\"dialog\" aria-labelledby=\"guardrail-title\" class=\"sx-gr-card\" data-tone=\"warn\">"
                + "<div class=\"sx-gr-top\">" + SecUi.badge("policy", 5) + "<div class=\"sx-eyebrow\">ACTION GUARDRAIL</div></div>"
                + "<h1 id=\"guardrail-title\" class=\"sx-title\">Operator reason required</h1>"
                + "<p class=\"sx-lead\">" + esc(message) + "</p>"
                + "<form method='post' action='/action' data-m3-full class=\"sx-form sx-gr-form\">" + hidden
                + SecUi.field("Reason", "<textarea name='reason' rows='4' maxlength='500' required autofocus placeholder='Describe why this action is necessary now' data-sx-count-to='#gr-count'></textarea>")
                + "<div class=\"sx-gr-chips\" role=\"group\" aria-label=\"Common reasons\">"
                + "<button type=\"button\" class=\"sx-fc\" data-sx-reason=\"Planned maintenance\">Planned maintenance</button>"
                + "<button type=\"button\" class=\"sx-fc\" data-sx-reason=\"Fixing a reported problem\">Fixing a reported problem</button>"
                + "<button type=\"button\" class=\"sx-fc\" data-sx-reason=\"Player or rule violation\">Player or rule violation</button>"
                + "<button type=\"button\" class=\"sx-fc\" data-sx-reason=\"Requested by the owner\">Requested by the owner</button></div>"
                + "<div class=\"sx-gr-foot\"><span class=\"sx-small\" id=\"gr-count\">0 / 500</span><span class=\"sp\"></span>"
                + "<a href='" + esc(returnTo) + "' class=\"sx-btn text\">Cancel</a>"
                + SecUi.button("warn", "verified_user", "Continue", null) + "</div>"
                + "</form></section></div>" + SecUi.close();
        return HtmlTemplate.page("Reason required", "", content);
    }

    private static String safeReturn(String value) {
        if (value != null && value.startsWith("/") && !value.startsWith("//")
                && !value.contains("\\") && !value.contains("\r") && !value.contains("\n")) {
            return value;
        }
        return "/";
    }

    private static String esc(String value) {
        if (value == null) return "";
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }
}
