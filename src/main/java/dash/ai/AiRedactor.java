package dash.ai;

import java.util.regex.Pattern;

public final class AiRedactor {
    // Covers plain "key: value" / "key=value" as well as JSON ("password": "x"), quoted YAML values and keys with a
    // prefix or suffix (bridge-secret, api_key_2). The value may be quoted, in which case the whole quoted string goes.
    // The match starts at the keyword (a prefix is not needed: only the value is replaced) and the suffix is bounded,
    // so no input makes the pattern cost more than a constant per position.
    private static final Pattern SECRET_ASSIGNMENT = Pattern.compile(
            "(?i)((?:api[_-]?key|token|secret|passw(?:or)?d|authorization|cookie|session|private[_-]?key|salt|hash)"
                    + "[A-Za-z0-9_.-]{0,48}[\"']?\\s*[:=]\\s*)(\"(?:[^\"\\\\]|\\\\.)*\"|'[^']*'|[^\\s,;}\\]]+)");
    private static final Pattern BEARER = Pattern.compile("(?i)bearer\\s+[A-Za-z0-9._~+/-]{12,}");
    private static final Pattern EMAIL = Pattern.compile("(?i)\\b[A-Z0-9._%+-]{1,64}@[A-Z0-9.-]{1,255}\\.[A-Z]{2,24}\\b");
    private static final Pattern IPV4 = Pattern.compile("(?<![\\d.])(?:\\d{1,3}\\.){3}\\d{1,3}(?![\\d.])");
    private static final Pattern GOOGLE_KEY = Pattern.compile("\\bAIza[A-Za-z0-9_-]{20,}\\b");
    // Whole header lines: the value of Cookie / Set-Cookie / Authorization (Basic, Bearer, ...) is never needed.
    private static final Pattern COOKIE_HEADER = Pattern.compile("(?i)\\b(set-cookie|cookie)\\s*:\\s*[^\\r\\n]+");
    private static final Pattern AUTH_HEADER = Pattern.compile("(?i)\\bauthorization\\s*:\\s*[^\\r\\n]+");
    private static final Pattern DISCORD_WEBHOOK = Pattern.compile(
            "(?i)https?://(?:[a-z0-9-]+\\.)?discord(?:app)?\\.com/api/(?:v\\d+/)?webhooks/\\d+/[A-Za-z0-9_-]+");
    // Provider token shapes: GitHub, Anthropic/OpenAI style sk-, Slack, AWS access keys, JWTs.
    private static final Pattern TOKEN_SHAPES = Pattern.compile(
            "\\b(?:dash_(?:pat|ak)_[A-Za-z0-9_.-]{8,}|gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|sk-[A-Za-z0-9_-]{16,}|xox[abprs]-[A-Za-z0-9-]{10,}"
                    + "|AKIA[0-9A-Z]{16}|eyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,})");
    // user:password@host inside URLs (jdbc, mongodb, https ...).
    private static final Pattern URL_USERINFO = Pattern.compile("(?i)(://)[^/\\s:@]+:[^@\\s/]+@");

    private AiRedactor() {
    }

    public static String redact(String input, int maxChars) {
        String value = input == null ? "" : input;
        // Bound the work to what can be returned: the patterns below are linear per start position, and a huge value
        // (a 1 MB log line, a big file) must not cost more than its share. A secret cut in half stays masked: the
        // part that is left still follows its key.
        int limit = Math.max(0, maxChars);
        if (value.length() > limit + 256) {
            value = value.substring(0, limit + 256);
        }
        // Whole credential headers first, then URLs with embedded credentials and webhook URLs.
        value = COOKIE_HEADER.matcher(value).replaceAll("$1: [REDACTED]");
        value = AUTH_HEADER.matcher(value).replaceAll("Authorization: [REDACTED]");
        value = DISCORD_WEBHOOK.matcher(value).replaceAll("[REDACTED_WEBHOOK]");
        value = URL_USERINFO.matcher(value).replaceAll("$1[REDACTED]@");
        value = TOKEN_SHAPES.matcher(value).replaceAll("[REDACTED_TOKEN]");
        // Bearer tokens: "Authorization: Bearer abc..." must lose the token, not just the word "Bearer".
        value = BEARER.matcher(value).replaceAll("Bearer [REDACTED]");
        value = SECRET_ASSIGNMENT.matcher(value).replaceAll("$1[REDACTED]");
        value = GOOGLE_KEY.matcher(value).replaceAll("[REDACTED_GOOGLE_KEY]");
        value = EMAIL.matcher(value).replaceAll("[REDACTED_EMAIL]");
        value = IPV4.matcher(value).replaceAll("[REDACTED_IP]");
        return value.length() <= limit ? value : value.substring(0, limit) + "\n[TRUNCATED]";
    }
}
