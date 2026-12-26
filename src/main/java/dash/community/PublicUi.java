package dash.community;

import dash.web.HtmlTemplate;
import dash.web.M3;

/**
 * Shared building blocks of the public community pages (status, applications, appeals): the signed-out page frame of the
 * panel (same look as the login and report pages), form fields, notices. Every dynamic value goes through {@link M3#esc}
 * here or at the call site. No page built with this class contains an admin link, a session value or the panel shell.
 * Platform free (uses the panel's own page frame).
 */
public final class PublicUi {
    /** Name of the honeypot field; real visitors never see or fill it. */
    public static final String HONEYPOT = "contact_me_url";
    public static final String TOKEN = "form_token";

    private PublicUi() {
    }

    private static volatile String brand = "";

    /** The site title of the public website ("" = the panel's default); shown in the browser tab of every public page. */
    public static void setBrand(String title) {
        brand = title == null ? "" : title.trim();
    }

    public static String brand() {
        return brand;
    }

    /** A complete document: the panel's signed-out frame around {@code inner}. */
    public static String page(String title, String inner) {
        String html = HtmlTemplate.authPage(title, inner);
        String name = brand;
        return name.isEmpty() ? html : html.replace(" - Dash Admin</title>", " - " + M3.esc(name) + "</title>");
    }

    /** One centered card with an icon, eyebrow, headline, lead text and a body (HTML, already escaped). Line breaks in the lead are kept. */
    public static String card(String icon, String eyebrow, String title, String lead, String body, int maxWidth) {
        return "<div style=\"margin:auto;width:100%;max-width:" + maxWidth + "px;background:var(--bg);border-radius:40px;padding:36px;display:flex;flex-direction:column;gap:20px;"
                + "position:relative;overflow:hidden;box-sizing:border-box;animation:m3pop .5s var(--exp)\">"
                + M3.shapeSvg(2, 240, "var(--pc)", "position:absolute;right:-100px;top:-100px;pointer-events:none")
                + "<div style=\"position:relative;display:flex;align-items:center;gap:16px\"><div style=\"position:relative;width:56px;height:56px;flex:none\">"
                + M3.shapeSvg(0, 56, "var(--p)", "position:absolute;inset:0")
                + "<span class=\"material-symbols-rounded\" style=\"position:absolute;inset:0;display:grid;place-items:center;color:var(--op);font-size:28px;font-variation-settings:'FILL' 1\">"
                + M3.esc(icon) + "</span></div><div style=\"font-size:12px;font-weight:700;letter-spacing:.6px;color:var(--p);text-transform:uppercase\">" + M3.esc(eyebrow) + "</div></div>"
                + "<div style=\"position:relative\"><h1 style=\"margin:0;font-size:32px;line-height:40px;font-weight:650;font-variation-settings:'wdth' 118;overflow-wrap:anywhere\">" + M3.esc(title) + "</h1>"
                + (lead == null || lead.isEmpty() ? "" : "<p style=\"margin:8px 0 0;font-size:16px;line-height:24px;color:var(--onv);overflow-wrap:anywhere;white-space:pre-line\">" + lead + "</p>")
                + "</div>" + body + "</div>";
    }

    public static String field(String label, String control) {
        return M3.field(label, control, "var(--bg)");
    }

    /** {@code tone}: ok | warn | err | info. {@code text} must already be escaped. */
    public static String notice(String tone, String text) {
        String icon = switch (tone) {
            case "ok" -> "task_alt";
            case "err" -> "error";
            case "warn" -> "warning";
            default -> "info";
        };
        return M3.banner(icon, text, tone);
    }

    /** The start of a public form: method POST, the signed token and the invisible honeypot. */
    public static String formStart(String action, String token) {
        return "<form method=\"post\" action=\"" + M3.esc(action) + "\" autocomplete=\"off\" style=\"position:relative;display:flex;flex-direction:column;gap:18px;margin:0\">"
                + "<input type=\"hidden\" name=\"" + TOKEN + "\" value=\"" + M3.esc(token) + "\">"
                + "<label aria-hidden=\"true\" style=\"position:absolute;left:-10000px;top:auto;width:1px;height:1px;overflow:hidden\">Leave this empty "
                + "<input name=\"" + HONEYPOT + "\" tabindex=\"-1\" autocomplete=\"off\"></label>";
    }

    public static String submit(String icon, String label) {
        return "<button type=\"submit\" style=\"height:56px;border:0;border-radius:28px;background:var(--p);color:var(--op);font-size:16px;font-weight:600;display:flex;"
                + "align-items:center;justify-content:center;gap:10px;cursor:pointer\" style-hover=\"border-radius:18px\"><span class=\"material-symbols-rounded\">"
                + M3.esc(icon) + "</span>" + M3.esc(label) + "</button></form>";
    }

    public static String input(String name, String label, String value, int max, boolean required, String placeholder) {
        return field(label, "<input name=\"" + M3.esc(name) + "\" maxlength=\"" + max + "\"" + (required ? " required" : "") + " value=\"" + M3.esc(value)
                + "\" placeholder=\"" + M3.esc(placeholder) + "\" autocomplete=\"off\" spellcheck=\"false\">");
    }

    public static String area(String name, String label, String value, int max, boolean required, int rows) {
        return field(label, "<textarea name=\"" + M3.esc(name) + "\" maxlength=\"" + max + "\" rows=\"" + rows + "\"" + (required ? " required" : "") + ">" + M3.esc(value) + "</textarea>");
    }

    /** A paragraph of visitor text shown back (escaped, line breaks kept). */
    public static String quote(String text) {
        return "<div style=\"white-space:pre-wrap;overflow-wrap:anywhere;padding:12px 16px;border-radius:16px;background:var(--sc2);color:var(--osc2)\">" + M3.esc(text) + "</div>";
    }

    /** Escaped text with line breaks kept, for staff pages that show visitor text. */
    public static String multiline(String text) {
        return "<div style=\"white-space:pre-wrap;overflow-wrap:anywhere\">" + M3.esc(text) + "</div>";
    }

    /** The page for a refused request that is not worth a card of its own. */
    public static String simple(String icon, String title, String text) {
        return page(title, card(icon, "Server community", title, M3.esc(text), "", 520));
    }
}
