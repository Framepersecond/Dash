package dash.rotation;

import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * The configured Discord webhooks as the rotation page needs them. The platform installs one implementation
 * ({@link Holder}); the module never touches the configuration list itself. Platform free.
 */
public interface WebhookStore {

    record Hook(String url, List<String> events) {
    }

    /** The configured webhooks in config order. */
    List<Hook> list();

    /** Replaces the URL of the webhook at {@code index}, keeping its events; false when the index is gone or saving failed. */
    boolean replaceUrl(int index, String newUrl);

    final class Holder {
        private static volatile WebhookStore installed;

        private Holder() {
        }

        public static void install(WebhookStore store) {
            installed = store;
        }

        public static void uninstall(WebhookStore store) {
            if (installed == store) {
                installed = null;
            }
        }

        public static WebhookStore current() {
            return installed;
        }
    }

    /** Sends the test message. {@code overrideBase} (test servers only, loopback http) replaces scheme and host of the URL. */
    interface Sender {
        /** HTTP status of the answer; throws when there was none. */
        int send(String url, String json, String overrideBase) throws IOException;
    }

    /** Real sender: POST, no redirects, short timeouts. */
    final class HttpSender implements Sender {
        @Override
        public int send(String url, String json, String overrideBase) throws IOException {
            URI target = URI.create(url);
            if (overrideBase != null && !overrideBase.isBlank()) {
                URI base = URI.create(overrideBase.trim());
                String host = base.getHost() == null ? "" : base.getHost();
                if (!"http".equalsIgnoreCase(base.getScheme()) || !(host.equals("127.0.0.1") || host.equals("localhost") || host.equals("[::1]") || host.equals("::1"))) {
                    throw new IOException("test override must be a loopback http address");
                }
                target = URI.create(base.getScheme() + "://" + base.getRawAuthority() + target.getRawPath());
            }
            HttpURLConnection c = (HttpURLConnection) target.toURL().openConnection();
            c.setInstanceFollowRedirects(false);
            c.setRequestMethod("POST");
            c.setRequestProperty("Content-Type", "application/json");
            c.setDoOutput(true);
            c.setConnectTimeout(5000);
            c.setReadTimeout(8000);
            byte[] body = json.getBytes(StandardCharsets.UTF_8);
            try (OutputStream out = c.getOutputStream()) {
                out.write(body);
            }
            int status = c.getResponseCode();
            c.disconnect();
            return status;
        }
    }
}
