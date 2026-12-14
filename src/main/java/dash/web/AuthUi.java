package dash.web;

/** Building blocks of the design's login card, shared by login, setup and the waiting room. */
final class AuthUi {

    private AuthUi() {
    }

    /** Card with the decorative corner shape, the logo mark and the headline. */
    static String cardStart(String icon, String title, String subtitle) {
        return "<div class=\"m3-auth-card\" style=\"margin:auto;width:100%;max-width:440px;background:var(--bg);border-radius:48px;padding:40px;display:flex;flex-direction:column;gap:28px;position:relative;overflow:hidden;box-sizing:border-box;animation:m3splash .5s var(--exp) both\">"
                + M3.shapeSvg(2, 280, "var(--pc)", "position:absolute;right:-110px;top:-110px;pointer-events:none")
                + "<div style=\"position:relative;width:72px;height:72px\">" + M3.shapeSvg(0, 72, "var(--p)", "position:absolute;inset:0")
                + "<span class=\"material-symbols-rounded\" style=\"position:absolute;inset:0;display:grid;place-items:center;color:var(--op);font-size:34px;font-variation-settings:'FILL' 1\">"
                + icon + "</span></div>"
                + "<div style=\"position:relative;display:flex;flex-direction:column;gap:8px\"><h1 style=\"margin:0;font-size:clamp(28px,8vw,36px);line-height:1.2;font-weight:650;font-variation-settings:'wdth' 118;letter-spacing:-.5px\">"
                + M3.esc(title) + "</h1><p style=\"margin:0;font-size:16px;line-height:24px;color:var(--onv)\">" + M3.esc(subtitle) + "</p></div>";
    }

    static String cardEnd() {
        return "</div>";
    }

    /** Outlined text field with the design's notched label (label turns primary while focused). */
    static String field(String label, String input) {
        String styled = input.replaceFirst("<(input|select|textarea)",
                "<$1 style=\"width:100%;box-sizing:border-box;height:56px;border-radius:12px;border:1px solid var(--ol);background:transparent;padding:0 16px;color:var(--on);font-size:16px;outline:none;box-shadow:none\" style-focus=\"border:2px solid var(--p);padding:0 15px\"");
        return "<label class=\"m3-field\" style=\"position:relative;display:block\"><span style=\"position:absolute;top:-9px;left:12px;padding:0 4px;background:var(--bg);font-size:12px;line-height:16px;color:var(--onv);font-weight:500;z-index:1\">"
                + M3.esc(label) + "</span>" + styled + "</label>";
    }

    static String notice(String icon, String text, boolean error) {
        return "<div role=\"" + (error ? "alert" : "status") + "\" style=\"position:relative;display:flex;align-items:center;gap:12px;padding:14px 16px;border-radius:20px;background:"
                + (error ? "var(--ec)" : "var(--warnc)") + ";color:" + (error ? "var(--oec)" : "var(--onwarnc)") + ";font-weight:500\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">"
                + icon + "</span><span>" + M3.esc(text) + "</span></div>";
    }
}
