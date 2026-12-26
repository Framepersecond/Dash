package dash.offsite;

import dash.mcp.McpJson;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * The four calls of Google's sign-in "for TV and limited-input devices" (OAuth 2.0 device flow): ask for a code, ask whether the
 * person agreed, renew the access token, take the permission back. The addresses are fixed; only the tests pass others. Redirects
 * are not followed, answers are small, and no message contains a credential. Platform free.
 */
public final class GoogleSignIn {
    /** Files Dash created itself, nothing else in the Drive of the person. On Google's list of scopes for this sign-in; not sensitive. */
    public static final String SCOPE = "https://www.googleapis.com/auth/drive.file";
    private static final String DEVICE_GRANT = "urn:ietf:params:oauth:grant-type:device_code";
    private static final int ATTEMPTS = 3;

    /** The addresses of Google. There is no setting for them. */
    public record Hosts(String device, String token, String revoke, String api) {
        public static final Hosts GOOGLE = new Hosts("https://oauth2.googleapis.com/device/code", "https://oauth2.googleapis.com/token",
                "https://oauth2.googleapis.com/revoke", DriveTarget.DEFAULT_API);
    }

    /** The OAuth client of the owner. */
    public record Client(String id, String secret) {
        @Override
        public String toString() {
            return "Client[" + OffsiteSettings.mask(id) + "]";
        }
    }

    /** What Google answered to the request for a code. {@code deviceCode} is a credential and stays in memory. */
    record Code(String deviceCode, String userCode, String url, long lifetimeSeconds, long intervalSeconds) {
        @Override
        public String toString() {
            return "Code[" + url + "]";
        }
    }

    enum State {
        PENDING, SLOW_DOWN, GRANTED, DENIED, EXPIRED, FAILED
    }

    /** One answer while waiting; {@code refreshToken} and {@code accessToken} only for {@link State#GRANTED}. */
    record Answer(State state, String message, String refreshToken, String accessToken, long accessSeconds) {
        @Override
        public String toString() {
            return "Answer[" + state + "]";
        }
    }

    record Access(String token, long seconds) {
        @Override
        public String toString() {
            return "Access[]";
        }
    }

    /** Google ended the permission; only a new sign-in helps. */
    static final class GrantLost extends IOException {
        private static final long serialVersionUID = 1L;

        GrantLost() {
            super("Google has ended the connection (invalid_grant). Connect again.");
        }
    }

    private final Hosts hosts;
    private final HttpClient client;
    private final HttpSupport.Sleeper sleeper;

    public GoogleSignIn(Hosts hosts, HttpClient client, HttpSupport.Sleeper sleeper) {
        this.hosts = hosts;
        this.client = client;
        this.sleeper = sleeper;
    }

    Hosts hosts() {
        return hosts;
    }

    // ------------------------------------------------------------------ input rules

    /** Why the client cannot be right, or null. */
    static String clientProblem(String id, String secret) {
        if (id == null || !id.matches("[0-9]{3,30}-[a-z0-9]{8,80}\\.apps\\.googleusercontent\\.com")) {
            return "This is not a client ID. It ends in .apps.googleusercontent.com.";
        }
        if (secret == null || !secret.matches("[A-Za-z0-9_-]{10,200}")) {
            return "This is not a client secret. Copy it from the window \"OAuth client created\".";
        }
        return null;
    }

    /** The page the person opens. It is shown as a link, so only an https page of google.com is accepted. */
    static boolean googlePage(String url) {
        try {
            URI uri = URI.create(url);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getUserInfo() == null && uri.getPort() == -1 && (host.equals("google.com") || host.endsWith(".google.com"));
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    // ------------------------------------------------------------------ calls

    private HttpResponse<String> post(String url, Map<String, String> form) throws IOException, InterruptedException {
        StringBuilder b = new StringBuilder();
        form.forEach((k, v) -> b.append(b.length() == 0 ? "" : "&").append(URLEncoder.encode(k, StandardCharsets.UTF_8)).append('=').append(URLEncoder.encode(v, StandardCharsets.UTF_8)));
        return client.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30)).header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(b.toString())).build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private static Map<String, Object> json(HttpResponse<String> r) {
        try {
            return McpJson.parseObject(r.body());
        } catch (RuntimeException ex) {
            return Map.of();
        }
    }

    private static String text(Map<String, Object> m, String key) {
        Object v = m.get(key);
        return v instanceof String s ? s : "";
    }

    private static long number(Map<String, Object> m, String key, long fallback) {
        return m.get(key) instanceof Number n ? n.longValue() : fallback;
    }

    /** The error word of an answer, reduced to harmless characters. */
    private static String error(Map<String, Object> m) {
        String e = text(m, "error").isEmpty() ? text(m, "error_code") : text(m, "error");
        return e.matches("[a-z_]{1,60}") ? e : "";
    }

    /** A sentence for an error word that means "your client or your project is not set up right". */
    private static String explain(String error, int status) {
        return switch (error) {
            case "invalid_client", "unauthorized_client" -> "Google does not accept the client (invalid_client). Its type must be \"TVs and Limited Input devices\", and ID and secret must belong together.";
            case "org_internal" -> "This project only allows accounts of its own organisation (org_internal). Choose \"External\" as audience.";
            case "admin_policy_enforced" -> "The administrator of this Google Workspace account does not allow it (admin_policy_enforced).";
            case "invalid_scope" -> "Google does not allow access to Drive for this client (invalid_scope).";
            case "rate_limit_exceeded" -> "Google received too many requests (rate_limit_exceeded). Wait a few minutes.";
            default -> "Google refused the request" + (error.isEmpty() ? " (HTTP " + status + ")" : " (" + error + ")") + ".";
        };
    }

    Code start(Client c) throws IOException {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("client_id", c.id());
        form.put("scope", SCOPE);
        HttpResponse<String> r = HttpSupport.withRetry(() -> post(hosts.device(), form), ATTEMPTS, sleeper);
        Map<String, Object> m = json(r);
        if (r.statusCode() != 200) {
            throw new OffsiteTarget.TargetException(explain(error(m), r.statusCode()), HttpSupport.transientStatus(r.statusCode()));
        }
        String url = text(m, "verification_url").isEmpty() ? text(m, "verification_uri") : text(m, "verification_url");
        String user = text(m, "user_code");
        if (text(m, "device_code").isEmpty() || !user.matches("[A-Za-z0-9-]{4,30}") || !googlePage(url)) {
            throw new OffsiteTarget.TargetException("Google returned an unreadable answer.", true);
        }
        return new Code(text(m, "device_code"), user, url, Math.max(60, Math.min(3600, number(m, "expires_in", 1800))), Math.max(1, Math.min(60, number(m, "interval", 5))));
    }

    /** One question "did the person agree?". Network trouble counts as "not yet". */
    Answer poll(Client c, String deviceCode) {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("client_id", c.id());
        form.put("client_secret", c.secret());
        form.put("device_code", deviceCode);
        form.put("grant_type", DEVICE_GRANT);
        HttpResponse<String> r;
        try {
            r = post(hosts.token(), form);
        } catch (IOException ex) {
            return new Answer(State.PENDING, "", null, null, 0);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return new Answer(State.PENDING, "", null, null, 0);
        }
        Map<String, Object> m = json(r);
        if (r.statusCode() == 200) {
            String refresh = text(m, "refresh_token");
            String access = text(m, "access_token");
            if (refresh.isEmpty() || access.isEmpty()) {
                return new Answer(State.FAILED, "Google returned an unreadable answer.", null, null, 0);
            }
            if (!(" " + text(m, "scope") + " ").contains(" " + SCOPE + " ")) {
                return new Answer(State.FAILED, "The access to Google Drive was not ticked. Start again and allow it.", null, null, 0);
            }
            return new Answer(State.GRANTED, "", refresh, access, number(m, "expires_in", 3000));
        }
        String error = error(m);
        return switch (error) {
            case "authorization_pending" -> new Answer(State.PENDING, "", null, null, 0);
            case "slow_down" -> new Answer(State.SLOW_DOWN, "", null, null, 0);
            case "access_denied" -> new Answer(State.DENIED, "The sign-in was refused at Google. Nothing was connected.", null, null, 0);
            case "expired_token", "invalid_grant" -> new Answer(State.EXPIRED, "The code is no longer valid. Get a new one.", null, null, 0);
            default -> HttpSupport.transientStatus(r.statusCode()) ? new Answer(State.SLOW_DOWN, "", null, null, 0) : new Answer(State.FAILED, explain(error, r.statusCode()), null, null, 0);
        };
    }

    Access refresh(Client c, String refreshToken) throws IOException {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("client_id", c.id());
        form.put("client_secret", c.secret());
        form.put("refresh_token", refreshToken);
        form.put("grant_type", "refresh_token");
        HttpResponse<String> r = HttpSupport.withRetry(() -> post(hosts.token(), form), ATTEMPTS, sleeper);
        Map<String, Object> m = json(r);
        if (r.statusCode() != 200) {
            String error = error(m);
            if (error.equals("invalid_grant")) {
                throw new GrantLost();
            }
            throw new OffsiteTarget.TargetException(explain(error, r.statusCode()), HttpSupport.transientStatus(r.statusCode()));
        }
        String token = text(m, "access_token");
        if (token.isEmpty()) {
            throw new OffsiteTarget.TargetException("Google returned an unreadable answer.", true);
        }
        return new Access(token, number(m, "expires_in", 3000));
    }

    /** Takes the permission back at Google; false when Google did not confirm it. */
    boolean revoke(String refreshToken) {
        try {
            return post(hosts.revoke(), Map.of("token", refreshToken)).statusCode() == 200;
        } catch (IOException ex) {
            return false;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** The e-mail address of the connected account, "" when Google does not tell. */
    String account(String accessToken) {
        try {
            HttpResponse<String> r = client.send(HttpRequest.newBuilder(URI.create(hosts.api() + "/drive/v3/about?fields=user(emailAddress)")).timeout(Duration.ofSeconds(20))
                    .header("Authorization", "Bearer " + accessToken).GET().build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            Object user = json(r).get("user");
            String mail = user instanceof Map<?, ?> u && u.get("emailAddress") instanceof String s ? s : "";
            return mail.matches("[^\\s@<>\"]{1,100}@[A-Za-z0-9.-]{3,100}") ? mail : "";
        } catch (IOException ex) {
            return "";
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return "";
        }
    }
}
