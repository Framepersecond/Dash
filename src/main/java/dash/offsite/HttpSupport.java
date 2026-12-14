package dash.offsite;

import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Locale;

/** Shared HTTP plumbing of the network targets: one client, retries with a short back-off, endpoint rules. */
public final class HttpSupport {
    private HttpSupport() {
    }

    public interface Sleeper {
        void sleep(long millis);
    }

    static final Sleeper REAL_SLEEP = millis -> {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    };

    interface Call<T> {
        HttpResponse<T> run() throws IOException, InterruptedException;
    }

    static HttpClient client() {
        return HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(15))
                .followRedirects(HttpClient.Redirect.NEVER).build();
    }

    static boolean transientStatus(int status) {
        return status == 408 || status == 429 || status == 500 || status == 502 || status == 503 || status == 504;
    }

    /** Runs {@code call} up to {@code attempts} times; network errors and transient statuses are retried, the rest is returned. */
    static <T> HttpResponse<T> withRetry(Call<T> call, int attempts, Sleeper sleeper) throws IOException {
        IOException last = null;
        for (int i = 1; i <= attempts; i++) {
            try {
                HttpResponse<T> response = call.run();
                if (!transientStatus(response.statusCode()) || i == attempts) {
                    return response;
                }
                last = new OffsiteTarget.TargetException("HTTP " + response.statusCode(), true);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new OffsiteTarget.TargetException("Interrupted.", true, ex);
            } catch (OffsiteTarget.TargetException ex) {
                if (!ex.retryable() || i == attempts) {
                    throw ex;
                }
                last = ex;
            } catch (IOException ex) {
                last = ex;
                if (i == attempts) {
                    throw new OffsiteTarget.TargetException("Network error: " + clean(ex.getMessage()), true, ex);
                }
            }
            sleeper.sleep(500L * i * i);
        }
        throw last == null ? new OffsiteTarget.TargetException("Request failed.", true) : last;
    }

    static String clean(String text) {
        if (text == null) {
            return "unknown error";
        }
        String t = text.replaceAll("[\\r\\n\\t]+", " ").trim();
        return t.length() > 300 ? t.substring(0, 300) : t;
    }

    /**
     * An endpoint must be https; plain http is accepted for loopback, private networks and single-label host names
     * (a MinIO in the same network), because credentials never travel in clear text over the public internet then.
     */
    static String endpointProblem(String endpoint) {
        URI uri;
        try {
            uri = URI.create(endpoint.trim());
        } catch (IllegalArgumentException ex) {
            return "The endpoint is not a valid URL.";
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        String host = uri.getHost();
        if (host == null || host.isBlank() || uri.getUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null) {
            return "The endpoint must look like https://host[:port] without user name, query or fragment.";
        }
        String path = uri.getRawPath() == null ? "" : uri.getRawPath();
        if (!path.isEmpty() && !path.equals("/")) {
            return "The endpoint must not contain a path.";
        }
        if (scheme.equals("https")) {
            return null;
        }
        if (scheme.equals("http") && privateHost(host)) {
            return null;
        }
        return "Use https. Plain http is only accepted for this computer, private networks and local host names.";
    }

    static boolean privateHost(String host) {
        String h = host.toLowerCase(Locale.ROOT);
        if (h.equals("localhost") || h.endsWith(".localhost") || h.endsWith(".local") || h.endsWith(".lan")) {
            return true;
        }
        boolean literal = h.matches("[0-9.]+") || h.startsWith("[");
        if (!literal) {
            return !h.contains(".");
        }
        try {
            InetAddress a = InetAddress.getByName(h.startsWith("[") ? h.substring(1, h.length() - 1) : h);
            return a.isLoopbackAddress() || a.isSiteLocalAddress() || a.isLinkLocalAddress();
        } catch (IOException ex) {
            return false;
        }
    }

    static boolean loopbackHttp(String url) {
        try {
            URI uri = URI.create(url);
            return "http".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null
                    && (uri.getHost().equals("127.0.0.1") || uri.getHost().equalsIgnoreCase("localhost") || uri.getHost().equals("[::1]"));
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }
}
