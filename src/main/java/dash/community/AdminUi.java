package dash.community;

import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.web.M3;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Small helpers of the staff pages of the community modules (inside the panel shell). Platform free. */
public final class AdminUi {
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT).withZone(ZoneId.systemDefault());

    private AdminUi() {
    }

    public static String stamp(long millis) {
        return millis <= 0 ? "-" : STAMP.format(Instant.ofEpochMilli(millis));
    }

    /** Redirect back to {@code page} with a short message (the page shows it as a banner). */
    public static FeatureResponse back(String page, String text, boolean error) {
        String clean = NameRules.line(text, 300);
        return FeatureResponse.redirect(page + "?t=" + URLEncoder.encode(clean, StandardCharsets.UTF_8) + (error ? "&e=1" : ""));
    }

    /** The banner for {@code ?t=...&e=1}, or an empty string. */
    public static String notice(FeatureRequest r) {
        String text = r.query("t");
        if (text == null || text.isBlank()) {
            return "";
        }
        boolean err = r.query("e") != null;
        return M3.banner(err ? "error" : "check_circle", M3.esc(NameRules.line(text, 300)), err ? "err" : "ok");
    }

    public static String checkbox(String name, String label, boolean on, boolean disabled) {
        return "<label style=\"display:flex;gap:10px;align-items:flex-start;line-height:20px;padding:6px 0;cursor:pointer\"><input type=\"checkbox\" name=\"" + M3.esc(name) + "\" value=\"1\"" + (on ? " checked" : "")
                + (disabled ? " disabled" : "") + "> " + M3.esc(label) + "</label>";
    }

    /** {@code options}: {value, label} pairs. */
    public static String select(String name, String label, String[][] options, String current, boolean disabled) {
        StringBuilder sb = new StringBuilder("<select name=\"" + M3.esc(name) + "\"" + (disabled ? " disabled" : "") + ">");
        for (String[] o : options) {
            sb.append("<option value=\"").append(M3.esc(o[0])).append("\"").append(o[0].equals(current) ? " selected" : "").append(">").append(M3.esc(o[1])).append("</option>");
        }
        return M3.field(label, sb.append("</select>").toString(), "var(--scl)");
    }

    public static String input(String name, String label, String value, int max, boolean disabled) {
        return M3.field(label, "<input name=\"" + M3.esc(name) + "\" maxlength=\"" + max + "\" value=\"" + M3.esc(value) + "\" autocomplete=\"off\"" + (disabled ? " disabled" : "") + ">", "var(--scl)");
    }

    public static String area(String name, String label, String value, int max, int rows, boolean disabled) {
        return M3.field(label, "<textarea name=\"" + M3.esc(name) + "\" maxlength=\"" + max + "\" rows=\"" + rows + "\"" + (disabled ? " disabled" : "") + ">" + M3.esc(value) + "</textarea>", "var(--scl)");
    }

    /** A short help line below a field (plain text, escaped here). */
    public static String hint(String text) {
        return "<div style=\"font-size:12px;line-height:16px;color:var(--onv);margin-top:-6px;padding:0 16px\">" + M3.esc(text) + "</div>";
    }

    public static String formOpen(String action) {
        return "<form action=\"" + M3.esc(action) + "\" method=\"post\" style=\"display:flex;flex-direction:column;gap:12px;margin:0\">";
    }

    public static String number(FeatureRequest r, String name, long min, long max, long fallback) {
        String raw = r.form(name);
        try {
            long n = Long.parseLong(raw == null ? "" : raw.trim());
            return Long.toString(Math.max(min, Math.min(max, n)));
        } catch (NumberFormatException ex) {
            return Long.toString(fallback);
        }
    }
}
