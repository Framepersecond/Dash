package dash.web;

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
        String content = "<div data-screen-label=\"Reason required\" style=\"min-height:62vh;display:flex;align-items:center;justify-content:center;padding:16px 0\">"
                + "<section role=\"dialog\" aria-labelledby=\"guardrail-title\" style=\"width:100%;max-width:480px;background:var(--sch);border-radius:32px;padding:28px 24px 20px;display:flex;flex-direction:column;align-items:center;gap:16px;box-shadow:0 20px 60px rgba(0,0,0,.35);animation:m3pop .5s var(--exp);box-sizing:border-box\">"
                + "<div style=\"position:relative;width:64px;height:64px\">" + M3.shapeSvg(5, 64, "var(--warnc)", "position:absolute;inset:0;animation:m3spin 14s linear infinite")
                + "<span class=\"material-symbols-rounded\" style=\"position:absolute;inset:0;display:grid;place-items:center;color:var(--onwarnc);font-size:30px\">policy</span></div>"
                + "<div style=\"font-size:12px;font-weight:700;letter-spacing:.6px;color:var(--warn)\">ACTION GUARDRAIL</div>"
                + "<h1 id=\"guardrail-title\" style=\"margin:-8px 0 0;font-size:24px;line-height:32px;font-weight:650;font-variation-settings:'wdth' 112;text-align:center\">Operator reason required</h1>"
                + "<div style=\"font-size:14px;line-height:20px;color:var(--onv);text-align:center\">" + esc(message) + "</div>"
                + "<form method='post' action='/action' data-m3-full style=\"align-self:stretch;display:flex;flex-direction:column;gap:16px;margin:4px 0 0\">" + hidden
                + M3.field("Reason", "<textarea name='reason' rows='4' maxlength='500' required autofocus placeholder='Describe why this action is necessary now'></textarea>", "var(--sch)")
                + "<div style=\"display:flex;gap:8px;justify-content:flex-end;flex-wrap:wrap\"><a href='" + esc(returnTo)
                + "' class=\"m3b\" style=\"height:48px;padding:0 20px;border-radius:24px;color:var(--p);font-size:15px;font-weight:600;display:flex;align-items:center\" style-hover=\"background:var(--schh)\">Cancel</a>"
                + "<button type=\"submit\" style=\"height:48px;padding:0 24px;border:0;border-radius:16px;background:var(--warn);color:var(--warnc);font-size:15px;font-weight:600;display:flex;align-items:center;gap:8px;cursor:pointer\" style-hover=\"border-radius:24px\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">verified_user</span>Continue</button></div>"
                + "</form></section></div>";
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
