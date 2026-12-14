package dash.rotation;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * The NeoDash side of a bridge secret rotation, as the panel sees it. {@link Http} talks to the endpoints NeoDash serves
 * ({@code /api/bridge/peer-rotate}, {@code /api/bridge/peer-check}); tests use a fake.
 */
public interface BridgePeer {

    /**
     * @param ok            the peer answered 2xx
     * @param status        HTTP status, 0 when there was no answer (down, timeout)
     * @param neodashToDash only for checks: the peer could read this server with the secret it stores
     */
    record Reply(boolean ok, int status, boolean neodashToDash, String error) {
        public static Reply down(String error) {
            return new Reply(false, 0, false, error);
        }
    }

    /** Whether anything answers HTTP at the peer's address. */
    boolean reachable(SecretTools.NeoDashLink link);

    /** Tells the peer to store {@code newSecret}; authenticated with {@code currentSecret} (what the peer has now). */
    Reply push(SecretTools.NeoDashLink link, String currentSecret, String newSecret);

    /** Asks the peer whether it accepts {@code secret} and can read this server with its own stored secret. */
    Reply check(SecretTools.NeoDashLink link, String secret);

    /** Plain HTTP implementation. No redirects are followed and the secret only ever travels in the Authorization header. */
    final class Http implements BridgePeer {
        private static final int CONNECT_MS = 4000;
        private static final int READ_MS = 15000;

        @Override
        public boolean reachable(SecretTools.NeoDashLink link) {
            try {
                HttpURLConnection c = open(link.origin() + "/health", "GET", 3000, 3000);
                int status = c.getResponseCode();
                c.disconnect();
                return status > 0;
            } catch (IOException ex) {
                return false;
            }
        }

        @Override
        public Reply push(SecretTools.NeoDashLink link, String currentSecret, String newSecret) {
            return post(link, "/api/bridge/peer-rotate", currentSecret,
                    "server_id=" + link.serverId() + "&new_secret=" + URLEncoder.encode(newSecret, StandardCharsets.UTF_8));
        }

        @Override
        public Reply check(SecretTools.NeoDashLink link, String secret) {
            return post(link, "/api/bridge/peer-check", secret, "server_id=" + link.serverId());
        }

        private static Reply post(SecretTools.NeoDashLink link, String path, String bearer, String form) {
            try {
                HttpURLConnection c = open(link.origin() + path, "POST", CONNECT_MS, READ_MS);
                c.setRequestProperty("Authorization", "Bearer " + bearer);
                c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=utf-8");
                byte[] body = form.getBytes(StandardCharsets.UTF_8);
                c.setDoOutput(true);
                c.setFixedLengthStreamingMode(body.length);
                try (OutputStream out = c.getOutputStream()) {
                    out.write(body);
                }
                int status = c.getResponseCode();
                String text = "";
                try (InputStream in = status >= 400 ? c.getErrorStream() : c.getInputStream()) {
                    if (in != null) {
                        text = new String(in.readNBytes(8192), StandardCharsets.UTF_8);
                    }
                }
                c.disconnect();
                boolean ok = status >= 200 && status < 300 && text.contains("\"success\":true");
                return new Reply(ok, status, ok && text.contains("\"neodashToDash\":true"), ok ? "" : "HTTP " + status);
            } catch (IOException ex) {
                return Reply.down(ex.getClass().getSimpleName());
            }
        }

        private static HttpURLConnection open(String url, String method, int connectMs, int readMs) throws IOException {
            HttpURLConnection c = (HttpURLConnection) URI.create(url).toURL().openConnection();
            c.setInstanceFollowRedirects(false);
            c.setRequestMethod(method);
            c.setConnectTimeout(connectMs);
            c.setReadTimeout(readMs);
            return c;
        }
    }
}
