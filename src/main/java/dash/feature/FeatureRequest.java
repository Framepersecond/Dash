package dash.feature;

import java.util.Locale;
import java.util.Map;

/**
 * What a module handler gets to see about a request. By the time a handler runs, the host has already resolved the
 * session, checked CSRF for mutations, the permission and the main-admin rule: the handler never has to (and cannot)
 * repeat or skip those checks. {@link #can(String)} is there for finer, per-field decisions inside a page.
 */
public final class FeatureRequest {
    /** Set by the host, never taken from the browser. */
    static final String LANGUAGE = "x-dash-language";

    private final String method;
    private final String path;
    private final Map<String, String> query;
    private final Map<String, String> form;
    private final String body;
    private final Map<String, String> headers;
    private final String user;
    private final String clientIp;
    private final boolean mainAdmin;
    private final FeatureHost host;
    private final String sessionId;

    public FeatureRequest(String method, String path, Map<String, String> query, Map<String, String> form, String body,
            Map<String, String> headers, String user, String clientIp, boolean mainAdmin, FeatureHost host) {
        this(method, path, query, form, body, headers, user, clientIp, mainAdmin, host, "");
    }

    public FeatureRequest(String method, String path, Map<String, String> query, Map<String, String> form, String body,
            Map<String, String> headers, String user, String clientIp, boolean mainAdmin, FeatureHost host, String sessionId) {
        this.sessionId = sessionId == null ? "" : sessionId;
        this.method = method == null ? "GET" : method.toUpperCase(Locale.ROOT);
        this.path = path == null ? "" : path;
        this.query = query == null ? Map.of() : Map.copyOf(query);
        this.form = form == null ? Map.of() : Map.copyOf(form);
        this.body = body == null ? "" : body;
        this.headers = headers == null ? Map.of() : Map.copyOf(headers);
        this.user = user == null ? "" : user;
        this.clientIp = clientIp == null ? "" : clientIp;
        this.mainAdmin = mainAdmin;
        this.host = host;
    }

    public String method() {
        return method;
    }

    /** The request path, e.g. {@code /backups/offsite} or {@code /api/backups/status}. */
    public String path() {
        return path;
    }

    /** Decoded query parameter or null. */
    public String query(String name) {
        return query.get(name);
    }

    /** Decoded form field of a POST ({@code application/x-www-form-urlencoded}) or null. */
    public String form(String name) {
        return form.get(name);
    }

    /** Form field first, then query parameter; null when neither exists. */
    public String param(String name) {
        String value = form.get(name);
        return value != null ? value : query.get(name);
    }

    public String param(String name, String fallback) {
        String value = param(name);
        return value == null ? fallback : value;
    }

    public Map<String, String> queryParams() {
        return query;
    }

    public Map<String, String> formParams() {
        return form;
    }

    /** Raw request body (UTF-8), e.g. a JSON document for API endpoints; empty for GET. */
    public String body() {
        return body;
    }

    /** A request header (case-insensitive); only a small allow-list is exposed (Accept, Content-Type, X-Requested-With, Referer). */
    public String header(String name) {
        return name == null ? null : headers.get(name.toLowerCase(Locale.ROOT));
    }

    /** The panel language of the user, for pages that bring their own translated text ({@code en} when unknown). */
    public String language() {
        return headers.getOrDefault(LANGUAGE, "en");
    }

    /** The signed-in panel user (never empty inside a handler). */
    public String user() {
        return user;
    }

    public String clientIp() {
        return clientIp;
    }

    public boolean isMainAdmin() {
        return mainAdmin;
    }

    /** Whether the signed-in user holds {@code permission} (same rules as the host's own checks). */
    public boolean can(String permission) {
        return host != null && host.hasPermission(user, permission);
    }

    public FeatureHost host() {
        return host;
    }

    /** Opaque public id of the session this request belongs to (never the cookie token); empty when unknown. */
    public String sessionId() {
        return sessionId;
    }
}
