package dash.feature;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * What a module handler returns. The host turns it into an HTTP response through the same code path as every other
 * panel page, so the security headers, the Content-Type fallback and the {@code Cache-Control: no-store} default apply
 * automatically. A handler cannot set security headers or cookies; the few headers it may add are limited by
 * {@link #ALLOWED_HEADERS}.
 */
public final class FeatureResponse {
    /** Header names a module may set (everything else is dropped by the host). */
    public static final java.util.Set<String> ALLOWED_HEADERS = java.util.Set.of(
            "content-disposition", "retry-after", "cache-control", "x-dash-reason-required", "allow");

    public enum Kind {
        /** A body fragment wrapped in the panel shell (navigation, header). */
        PAGE,
        /** A complete HTML document sent as is. */
        HTML,
        JSON,
        TEXT,
        /** A redirect to a local path. */
        REDIRECT,
        /** An SVG image (public badges). */
        SVG,
        /** A file download: {@link #bytes()} with the content type in {@link #body()}. */
        BINARY
    }

    private final Kind kind;
    private final int status;
    private final String title;
    private final String body;
    private final Map<String, String> headers;
    private final byte[] bytes;

    private FeatureResponse(Kind kind, int status, String title, String body, Map<String, String> headers) {
        this(kind, status, title, body, headers, null);
    }

    private FeatureResponse(Kind kind, int status, String title, String body, Map<String, String> headers, byte[] bytes) {
        this.bytes = bytes;
        this.kind = kind;
        this.status = status;
        this.title = title == null ? "" : title;
        this.body = body == null ? "" : body;
        this.headers = headers;
    }

    /** A page inside the panel shell: {@code title} for the header, {@code bodyHtml} is the content fragment. */
    public static FeatureResponse page(String title, String bodyHtml) {
        return new FeatureResponse(Kind.PAGE, 200, title, bodyHtml, Map.of());
    }

    public static FeatureResponse html(String document) {
        return new FeatureResponse(Kind.HTML, 200, "", document, Map.of());
    }

    public static FeatureResponse json(String json) {
        return new FeatureResponse(Kind.JSON, 200, "", json, Map.of());
    }

    public static FeatureResponse text(String text) {
        return new FeatureResponse(Kind.TEXT, 200, "", text, Map.of());
    }

    /** An SVG image (only meaningful for public routes). */
    public static FeatureResponse svg(String svg) {
        return new FeatureResponse(Kind.SVG, 200, "", svg, Map.of());
    }

    /** Redirect to a local path ({@code /something}); anything else is refused by the host. */
    public static FeatureResponse redirect(String location) {
        return new FeatureResponse(Kind.REDIRECT, 302, "", location, Map.of());
    }

    /** A JSON error body {@code {"success":false,"error":"..."}} with the given status. */
    /** A binary download (for example a ZIP); add {@code Content-Disposition} with {@link #withHeader}. */
    public static FeatureResponse binary(byte[] data, String contentType) {
        return new FeatureResponse(Kind.BINARY, 200, "", contentType, Map.of(), data == null ? new byte[0] : data);
    }

    public static FeatureResponse error(int status, String message) {
        return new FeatureResponse(Kind.JSON, status, "", "{\"success\":false,\"error\":" + quote(message) + "}", Map.of());
    }

    public FeatureResponse withStatus(int newStatus) {
        return new FeatureResponse(kind, newStatus, title, body, headers, bytes);
    }

    public FeatureResponse withHeader(String name, String value) {
        Map<String, String> copy = new LinkedHashMap<>(headers);
        if (name != null && value != null) {
            copy.put(name.toLowerCase(Locale.ROOT), value);
        }
        return new FeatureResponse(kind, status, title, body, Map.copyOf(copy), bytes);
    }

    public byte[] bytes() {
        return bytes == null ? new byte[0] : bytes;
    }

    public Kind kind() {
        return kind;
    }

    public int status() {
        return status;
    }

    public String title() {
        return title;
    }

    public String body() {
        return body;
    }

    public Map<String, String> headers() {
        return headers;
    }

    /** Minimal JSON string quoting (control characters, quotes, backslashes, and U+2028/2029). */
    public static String quote(String value) {
        String text = value == null ? "" : value;
        StringBuilder out = new StringBuilder(text.length() + 2).append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20 || c == 0x2028 || c == 0x2029 || c == '<') {
                        out.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"').toString();
    }
}
