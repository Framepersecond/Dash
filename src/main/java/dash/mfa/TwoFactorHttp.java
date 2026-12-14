package dash.mfa;

import dash.security.HttpSecurity;
import dash.security.HitRateLimiter;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The WebAuthn endpoints below {@code /webauthn/}, platform free (JDK HTTP server only); the panel supplies
 * {@link Services}. All endpoints are POST + JSON, require the same-origin proof of the panel, answer
 * {@code Cache-Control: no-store} and never reveal why a check failed (the reason goes to the audit log only).
 *
 * <pre>
 *   /webauthn/login/options    anonymous   challenge for a passkey login (usernameless)
 *   /webauthn/login/finish     anonymous   verifies it and starts the session
 *   /webauthn/ticket/options   ticket      challenge for the passkey as second step after the password
 *   /webauthn/ticket/finish    ticket      verifies it and starts the session
 *   /webauthn/register/options session     creation options for a new passkey
 *   /webauthn/register/finish  session     verifies the attestation and stores the passkey
 * </pre>
 *
 * <p>rpId and origin: with a configured public panel URL ({@code panel-url}) they come from it (the only safe choice
 * behind a reverse proxy); without one they come from the Host header of the request and the connection's scheme.
 */
public final class TwoFactorHttp implements HttpHandler {
    /** What the panel provides. */
    public interface Services {
        /** Signed-in user of the request or null. */
        String sessionUser(HttpExchange t);

        boolean sameOrigin(HttpExchange t);

        String clientIp(HttpExchange t);

        /** Sends the response through the panel's responder (security headers, base path). */
        void send(HttpExchange t, int status, String body) throws IOException;

        /** Configured public panel URL, or "" when none. */
        String publicUrl();

        boolean https();

        /** Starts a panel session for the user (cookie on the response). */
        void startSession(HttpExchange t, String user, String method);

        /** Where to go after sign-in for this user (the panel's own gate: start page, or the security page). */
        String landingFor(String user);

        /** Human name of the relying party shown by the authenticator. */
        default String rpName() {
            return "Dash Panel";
        }
    }

    private static final long MAX_BODY = 48L * 1024L;

    private final TwoFactorService service;
    private final Services services;
    private final HitRateLimiter optionLimiter = new HitRateLimiter(40, java.time.Duration.ofMinutes(1));

    public TwoFactorHttp(TwoFactorService service, Services services) {
        this.service = service;
        this.services = services;
    }

    @Override
    public void handle(HttpExchange t) throws IOException {
        try {
            route(t);
        } catch (IOException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            json(t, 400, "{\"ok\":false}");
        }
    }

    private void route(HttpExchange t) throws IOException {
        String path = t.getRequestURI().getPath();
        if (!"POST".equals(t.getRequestMethod())) {
            t.getResponseHeaders().set("Allow", "POST");
            json(t, 405, "{\"ok\":false}");
            return;
        }
        if (!services.sameOrigin(t)) {
            json(t, 403, "{\"ok\":false}");
            return;
        }
        String ip = services.clientIp(t);
        if (!optionLimiter.allow(ip)) {
            t.getResponseHeaders().set("Retry-After", "60");
            json(t, 429, "{\"ok\":false}");
            return;
        }
        Map<String, Object> in;
        try {
            byte[] raw = HttpSecurity.readRequestBody(t, MAX_BODY);
            String text = new String(raw, StandardCharsets.UTF_8);
            in = text.isBlank() ? Map.of() : MiniJson.parseObject(text);
        } catch (HttpSecurity.RequestBodyTooLargeException ex) {
            json(t, 413, "{\"ok\":false}");
            return;
        } catch (IllegalArgumentException ex) {
            json(t, 400, "{\"ok\":false}");
            return;
        }
        Origin origin = origin(t);
        switch (path) {
            case "/webauthn/login/options" -> loginOptions(t, origin);
            case "/webauthn/login/finish" -> loginFinish(t, in, origin, ip);
            case "/webauthn/ticket/options" -> ticketOptions(t, in, origin);
            case "/webauthn/ticket/finish" -> ticketFinish(t, in, origin, ip);
            case "/webauthn/register/options" -> registerOptions(t, in, origin);
            case "/webauthn/register/finish" -> registerFinish(t, in, origin, ip);
            default -> json(t, 404, "{\"ok\":false}");
        }
    }

    // ------------------------------------------------------------------ origin / rpId

    /** Expected origin(s) and rpId for a request. */
    public record Origin(Set<String> origins, String rpId) {
    }

    public Origin origin(HttpExchange t) {
        return originFor(services.publicUrl(), services.https(), t.getRequestHeaders().getFirst("Host"));
    }

    /** Pure function (tested): configured URL wins; otherwise Host header and the connection's scheme. */
    public static Origin originFor(String publicUrl, boolean https, String hostHeader) {
        String scheme;
        String host;
        int port;
        try {
            if (publicUrl != null && !publicUrl.isBlank()) {
                URI uri = URI.create(publicUrl.trim());
                scheme = uri.getScheme() == null ? "https" : uri.getScheme().toLowerCase(Locale.ROOT);
                host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
                port = uri.getPort();
            } else {
                scheme = https ? "https" : "http";
                URI uri = URI.create(scheme + "://" + (hostHeader == null ? "" : hostHeader.trim()));
                host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
                port = uri.getPort();
            }
        } catch (IllegalArgumentException ex) {
            return new Origin(Set.of(), "");
        }
        if (host.isEmpty()) {
            return new Origin(Set.of(), "");
        }
        boolean defaultPort = port < 0 || (scheme.equals("https") && port == 443) || (scheme.equals("http") && port == 80);
        String hostPart = host.contains(":") && !host.startsWith("[") ? "[" + host + "]" : host;
        String origin = scheme + "://" + hostPart + (defaultPort ? "" : ":" + port);
        return new Origin(Set.of(origin), host);
    }

    private boolean ready(HttpExchange t, Origin o) throws IOException {
        if (o.rpId().isEmpty() || o.origins().isEmpty()) {
            json(t, 400, "{\"ok\":false,\"error\":\"origin\"}");
            return false;
        }
        return true;
    }

    // ------------------------------------------------------------------ anonymous endpoints

    private void loginOptions(HttpExchange t, Origin o) throws IOException {
        if (!ready(t, o)) {
            return;
        }
        TwoFactorService.PasskeyRequest req = service.loginRequest();
        json(t, 200, "{\"ok\":true,\"publicKey\":{\"challenge\":\"" + req.challenge() + "\",\"rpId\":" + q(o.rpId())
                + ",\"timeout\":120000,\"userVerification\":\"required\",\"allowCredentials\":[]}}");
    }

    private void loginFinish(HttpExchange t, Map<String, Object> in, Origin o, String ip) throws IOException {
        if (!ready(t, o)) {
            return;
        }
        Assertion a = assertion(in);
        if (a == null) {
            json(t, 400, "{\"ok\":false}");
            return;
        }
        TwoFactorService.Outcome out = service.loginWithPasskey(a.id, a.clientData, a.authData, a.signature, a.userHandle,
                o.origins(), o.rpId(), ip);
        finishLogin(t, out, "passkey");
    }

    private void ticketOptions(HttpExchange t, Map<String, Object> in, Origin o) throws IOException {
        if (!ready(t, o)) {
            return;
        }
        TwoFactorService.PasskeyRequest req = service.ticketPasskeyRequest(MiniJson.string(in, "ticket"));
        if (req == null) {
            json(t, 401, "{\"ok\":false}");
            return;
        }
        StringBuilder ids = new StringBuilder();
        for (String id : req.credentialIds()) {
            ids.append(ids.length() == 0 ? "" : ",").append("{\"type\":\"public-key\",\"id\":\"").append(id).append("\"}");
        }
        json(t, 200, "{\"ok\":true,\"publicKey\":{\"challenge\":\"" + req.challenge() + "\",\"rpId\":" + q(o.rpId())
                + ",\"timeout\":120000,\"userVerification\":\"preferred\",\"allowCredentials\":[" + ids + "]}}");
    }

    private void ticketFinish(HttpExchange t, Map<String, Object> in, Origin o, String ip) throws IOException {
        if (!ready(t, o)) {
            return;
        }
        Assertion a = assertion(in);
        String ticket = MiniJson.string(in, "ticket");
        if (a == null || ticket == null) {
            json(t, 400, "{\"ok\":false}");
            return;
        }
        TwoFactorService.Outcome out = service.submitTicketPasskey(ticket, a.id, a.clientData, a.authData, a.signature,
                o.origins(), o.rpId(), ip);
        finishLogin(t, out, "password+passkey");
    }

    private void finishLogin(HttpExchange t, TwoFactorService.Outcome out, String method) throws IOException {
        if (out.status() != TwoFactorService.Status.OK) {
            int code = out.status() == TwoFactorService.Status.LOCKED ? 429 : 401;
            json(t, code, "{\"ok\":false}");
            return;
        }
        services.startSession(t, out.user(), method);
        json(t, 200, "{\"ok\":true,\"redirect\":" + q(services.landingFor(out.user())) + "}");
    }

    // ------------------------------------------------------------------ session endpoints

    private void registerOptions(HttpExchange t, Map<String, Object> in, Origin o) throws IOException {
        String user = services.sessionUser(t);
        if (user == null) {
            json(t, 401, "{\"ok\":false}");
            return;
        }
        if (!ready(t, o)) {
            return;
        }
        String password = MiniJson.string(in, "password");
        if (!service.confirmPassword(user, password == null ? "" : password, services.clientIp(t))) {
            json(t, 403, "{\"ok\":false,\"error\":\"password\"}");
            return;
        }
        TwoFactorService.PasskeyRequest req = service.registrationRequest(user);
        if (req == null) {
            json(t, 409, "{\"ok\":false,\"error\":\"limit\"}");
            return;
        }
        StringBuilder exclude = new StringBuilder();
        for (String id : req.credentialIds()) {
            exclude.append(exclude.length() == 0 ? "" : ",").append("{\"type\":\"public-key\",\"id\":\"").append(id).append("\"}");
        }
        json(t, 200, "{\"ok\":true,\"publicKey\":{\"challenge\":\"" + req.challenge() + "\",\"rp\":{\"id\":" + q(o.rpId())
                + ",\"name\":" + q(services.rpName()) + "},\"user\":{\"id\":\"" + WebAuthn.b64u(req.userHandle())
                + "\",\"name\":" + q(user) + ",\"displayName\":" + q(user) + "},\"pubKeyCredParams\":[{\"type\":\"public-key\",\"alg\":-7},"
                + "{\"type\":\"public-key\",\"alg\":-257}],\"timeout\":120000,\"attestation\":\"none\","
                + "\"authenticatorSelection\":{\"residentKey\":\"required\",\"requireResidentKey\":true,\"userVerification\":\"required\"},"
                + "\"excludeCredentials\":[" + exclude + "]}}");
    }

    private void registerFinish(HttpExchange t, Map<String, Object> in, Origin o, String ip) throws IOException {
        String user = services.sessionUser(t);
        if (user == null) {
            json(t, 401, "{\"ok\":false}");
            return;
        }
        if (!ready(t, o)) {
            return;
        }
        String clientData = MiniJson.string(in, "clientDataJSON");
        String attestation = MiniJson.string(in, "attestationObject");
        if (clientData == null || attestation == null) {
            json(t, 400, "{\"ok\":false}");
            return;
        }
        try {
            TwoFactorService.Registration reg = service.finishRegistration(user, MiniJson.string(in, "name"),
                    WebAuthn.unb64u(clientData), WebAuthn.unb64u(attestation), o.origins(), o.rpId(), ip);
            StringBuilder codes = new StringBuilder();
            if (reg.newRecoveryCodes() != null) {
                for (String c : reg.newRecoveryCodes()) {
                    codes.append(codes.length() == 0 ? "" : ",").append(q(c));
                }
            }
            json(t, 200, "{\"ok\":true,\"name\":" + q(reg.passkey().name()) + ",\"recoveryCodes\":[" + codes + "]}");
        } catch (WebAuthn.VerifyException ex) {
            service.auditFailure("PASSKEY_REGISTER_FAILED", "user=" + user + " reason=" + ex.getMessage(), user, ip);
            json(t, 400, "{\"ok\":false}");
        } catch (IllegalArgumentException ex) {
            json(t, 400, "{\"ok\":false}");
        }
    }

    // ------------------------------------------------------------------ helpers

    private record Assertion(String id, byte[] clientData, byte[] authData, byte[] signature, byte[] userHandle) {
    }

    private static Assertion assertion(Map<String, Object> in) {
        String id = MiniJson.string(in, "id");
        String cd = MiniJson.string(in, "clientDataJSON");
        String ad = MiniJson.string(in, "authenticatorData");
        String sig = MiniJson.string(in, "signature");
        String uh = MiniJson.string(in, "userHandle");
        if (id == null || cd == null || ad == null || sig == null || id.length() > 2048) {
            return null;
        }
        try {
            return new Assertion(id, WebAuthn.unb64u(cd), WebAuthn.unb64u(ad), WebAuthn.unb64u(sig),
                    uh == null || uh.isEmpty() ? null : WebAuthn.unb64u(uh));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private void json(HttpExchange t, int status, String body) throws IOException {
        t.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        t.getResponseHeaders().set("Cache-Control", "no-store");
        services.send(t, status, body);
    }

    /** JSON string literal. */
    public static String q(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20 || c == '<' || c == '>' || c == '&') {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.append('"').toString();
    }
}
