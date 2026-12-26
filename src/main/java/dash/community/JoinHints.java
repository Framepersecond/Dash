package dash.community;

import dash.feature.FeatureHost;
import dash.feature.PublicSite;

/**
 * The line that tells a player who cannot join where to apply (whitelist) or appeal (ban). The platform adapter asks for it
 * through {@link CommunityPlatform.Holder}; nothing is returned when the feature is off, the hint is switched off, or no
 * public URL is known. Text is cleaned (no colour or control characters) and limited. Platform free.
 */
public final class JoinHints {
    public static final String DEFAULT_WHITELIST = "You are not whitelisted. Apply at {url}";
    public static final String DEFAULT_APPEAL = "Appeal this ban at {url}";
    static final int MAX = 480;
    /** Longest stored template and most lines of a hint (the kick screen shows several lines). */
    public static final int MAX_TEMPLATE = 400;
    public static final int MAX_LINES = 6;

    private JoinHints() {
    }

    /** The absolute public URL of {@code path} (needs the public base URL setting), or "" when it is not known. */
    public static String url(FeatureHost host, String path) {
        String url = PublicSite.absolute(host, path);
        return url != null && (url.startsWith("http://") || url.startsWith("https://")) ? url : "";
    }

    /** The finished text (line breaks of the template kept), or null for "say nothing". {@code {url}} in the template is replaced; without it the URL is appended. */
    public static String line(boolean on, String template, String fallback, String url) {
        if (!on || url == null || !(url.startsWith("http://") || url.startsWith("https://")) || url.length() > 200) {
            return null;
        }
        String text = clean(template == null || template.isBlank() ? fallback : template);
        String out = text.contains("{url}") ? text.replace("{url}", clean(url)) : text + " " + clean(url);
        out = out.trim();
        return out.length() > MAX ? out.substring(0, MAX) : out;
    }

    private static String clean(String raw) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < raw.length() && b.length() < 400; i++) {
            char c = raw.charAt(i);
            b.append(c == '\n' ? '\n' : Character.isISOControl(c) || c == '§' ? ' ' : c);
        }
        return b.toString();
    }
}
