package dash.update;

import java.net.URI;
import java.util.List;
import java.util.Locale;

/**
 * Which URLs the update manager may download a jar from: HTTPS only, default port, no user info, and a host on the list
 * (Modrinth's CDN, GitHub release hosts). A single extra origin can be allowed for tests: a loopback http address that
 * the operator configured as the local mock of the API; it is never reachable unless that test setting exists.
 * Platform free.
 */
public final class DownloadPolicy {
    public static final List<String> HOSTS = List.of("cdn.modrinth.com", "github.com", "objects.githubusercontent.com",
            "release-assets.githubusercontent.com");

    private final List<String> testOrigins;

    public DownloadPolicy(List<String> testOrigins) {
        this.testOrigins = testOrigins == null ? List.of() : List.copyOf(testOrigins);
    }

    public static DownloadPolicy production() {
        return new DownloadPolicy(List.of());
    }

    /** Null when the URL is allowed, else a short reason. */
    public String problem(String url) {
        URI uri;
        try {
            uri = URI.create(url == null ? "" : url.trim());
        } catch (IllegalArgumentException ex) {
            return "The download address is not a valid URL.";
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        if (uri.getUserInfo() != null || uri.getFragment() != null) {
            return "The download address must not carry user info.";
        }
        if (scheme.equals("https") && HOSTS.contains(host) && (uri.getPort() == -1 || uri.getPort() == 443)) {
            return null;
        }
        if (scheme.equals("http") && isLoopback(host) && uri.getPort() > 0) {
            String origin = "http://" + host + ":" + uri.getPort();
            for (String allowed : testOrigins) {
                if (allowed.equalsIgnoreCase(origin)) {
                    return null;
                }
            }
        }
        return "Jars are only downloaded from Modrinth or GitHub release hosts over HTTPS.";
    }

    /** True when this (allowed) URL is the loopback test origin, which needs the plain downloader. */
    public boolean isTestOrigin(String url) {
        try {
            URI uri = URI.create(url.trim());
            return "http".equalsIgnoreCase(uri.getScheme()) && isLoopback(uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT));
        } catch (RuntimeException ex) {
            return false;
        }
    }

    /** The origin of a configured test base ({@code http://127.0.0.1:port}); null unless it is loopback http. */
    public static String testOrigin(String base) {
        try {
            URI uri = URI.create(base == null ? "" : base.trim());
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            if ("http".equalsIgnoreCase(uri.getScheme()) && isLoopback(host) && uri.getPort() > 0) {
                return "http://" + host + ":" + uri.getPort();
            }
        } catch (RuntimeException ignored) {
            // not usable
        }
        return null;
    }

    private static boolean isLoopback(String host) {
        return host.equals("127.0.0.1") || host.equals("localhost") || host.equals("[::1]") || host.equals("::1");
    }
}
