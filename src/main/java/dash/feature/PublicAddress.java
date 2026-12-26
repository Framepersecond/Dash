package dash.feature;

import java.net.HttpURLConnection;
import java.net.URI;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The address players use to reach the public pages of this server (status page, forms, report links, join hints), without any set-up.
 *
 * <p>Order: the address the main admin typed under "Public address" in the plugin settings (an override, {@code public-site.base-url}),
 * else the address learned from the main admin's own browser, else the host of the configured panel URL. Learning happens only from
 * requests that carry a valid session of the main admin ({@link #learn}): an anonymous visitor can send any Host header and must never
 * decide which address is put into links and kick messages. An address on this machine (localhost, 127.x) is never learned: it would
 * be useless to a player. Platform free.
 */
public final class PublicAddress {
    /** Where the address that is in use comes from. */
    public enum Source { MANUAL, DETECTED, NONE }

    /** The address in use ({@code ""} when none is known), where it comes from, and both candidates for the settings page. */
    public record Info(String address, Source source, String manual, String detected) {
    }

    static final String MANUAL_KEY = PublicSite.K + "base-url";
    static final String RANK_KEY = PublicSite.K + "detected-rank";
    static final String DETECTED_KEY = PublicSite.K + "detected-base-url";
    private static final Pattern HOSTPORT = Pattern.compile("[A-Za-z0-9]([A-Za-z0-9.-]{0,98}[A-Za-z0-9])?(:[0-9]{1,5})?|\\[[0-9A-Fa-f:]{2,45}\\](:[0-9]{1,5})?");
    private static final Pattern URL = Pattern.compile("https?://[A-Za-z0-9.-]{1,100}(:[0-9]{1,5})?(/[A-Za-z0-9._~/-]{0,60})?");

    private PublicAddress() {
    }

    /** The address in use and its source. */
    public static Info info(FeatureHost host) {
        String manual = clean(host.configString(MANUAL_KEY, ""));
        String detected = clean(host.configString(DETECTED_KEY, ""));
        if (detected.isEmpty()) {
            detected = fromPanelUrl(host.configString("panel-url", ""), host);
        }
        if (!manual.isEmpty()) {
            return new Info(manual, Source.MANUAL, manual, detected);
        }
        if (!detected.isEmpty()) {
            return new Info(detected, Source.DETECTED, "", detected);
        }
        return new Info("", Source.NONE, "", "");
    }

    /** The address in use without a trailing slash, or "". */
    public static String base(FeatureHost host) {
        return host == null ? "" : info(host).address();
    }

    /** {@code https://host/path} or "" when it is not an acceptable address. */
    public static String clean(String raw) {
        String value = raw == null ? "" : raw.trim();
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        return URL.matcher(value).matches() ? value : "";
    }

    private static String fromPanelUrl(String panelUrl, FeatureHost host) {
        String url = clean(panelUrl);
        if (url.isEmpty()) {
            return "";
        }
        try {
            URI u = URI.create(url);
            return origin(host, u.getScheme(), u.getHost() + (u.getPort() > 0 ? ":" + u.getPort() : ""), true);
        } catch (RuntimeException ex) {
            return "";
        }
    }

    /**
     * Called for a request that carries a valid session of the main admin. {@code forwardedHost}/{@code forwardedProto} are only
     * looked at when the request came through a trusted proxy ({@code viaTrustedProxy}). Returns true when the stored address changed.
     */
    public static boolean learn(FeatureHost host, boolean tls, String hostHeader, String forwardedProto, String forwardedHost, boolean viaTrustedProxy, boolean mainAdmin) {
        String hostPort = viaTrustedProxy && forwardedHost != null && !forwardedHost.isBlank() ? forwardedHost.split(",")[0].trim() : hostHeader;
        String scheme = viaTrustedProxy && forwardedHost != null && !forwardedHost.isBlank()
                ? ("http".equalsIgnoreCase(forwardedProto == null ? "" : forwardedProto.split(",")[0].trim()) ? "http" : "https")
                : tls ? "https" : "http";
        String found = origin(host, scheme, hostPort, viaTrustedProxy && forwardedHost != null && !forwardedHost.isBlank());
        String current = clean(host.configString(DETECTED_KEY, ""));
        if (found.isEmpty() || found.equals(current)) {
            return false;
        }
        // A better address replaces the stored one; an equal one never does, so two valid addresses (domain and LAN IP) cannot flip-flop.
        String score = score(found, mainAdmin);
        String stored = host.configString(RANK_KEY, "");
        if (!current.isEmpty() && score.compareTo(stored.isEmpty() ? score(current, false) : stored) <= 0) {
            return false;
        }
        host.configSet(DETECTED_KEY, found);
        host.configSet(RANK_KEY, score);
        return true;
    }

    /**
     * The public address that follows from the address a browser used for the panel. Where the public pages are served depends on
     * the public site: on the panel's own port (site off, or also on the panel) the same address, else the same host on the site's port
     * (behind a proxy, the proxy's host as it is). Empty for local addresses.
     */
    static String origin(FeatureHost host, String scheme, String hostPort, boolean proxied) {
        if (hostPort == null || !HOSTPORT.matcher(hostPort.trim()).matches() || scheme == null) {
            return "";
        }
        String hp = hostPort.trim();
        String name = hp.startsWith("[") ? hp.substring(0, hp.indexOf(']') + 1) : hp.replaceFirst(":[0-9]+$", "");
        String port = hp.startsWith("[") ? (hp.indexOf("]:") > 0 ? hp.substring(hp.indexOf("]:") + 2) : "") : (hp.contains(":") ? hp.substring(hp.lastIndexOf(':') + 1) : "");
        if (isLocal(name)) {
            return "";
        }
        PublicSite site = PublicSite.of(host);
        boolean onPanel = site == null || site.servedOnPanel();
        String authority;
        if (onPanel || proxied) {
            authority = name + (port.isEmpty() ? "" : ":" + port);
        } else {
            authority = name + ":" + site.settings().port();
        }
        return clean(scheme.toLowerCase(Locale.ROOT) + "://" + authority);
    }

    /** The public pages moved to another port: the learned address follows. One without the old port belongs to a proxy and stays. */
    static void portMoved(FeatureHost host, long from, long to) {
        String known = clean(host.configString(DETECTED_KEY, ""));
        if (from != to && known.endsWith(":" + from)) {
            host.configSet(DETECTED_KEY, known.substring(0, known.length() - Long.toString(from).length()) + to);
        }
    }

    /** Sortable rank of an address: who saw it (main admin before ADMIN), a name before an IP, a public before a private address. */
    static String score(String address, boolean mainAdmin) {
        String name = "";
        try {
            name = URI.create(address).getHost();
        } catch (RuntimeException ex) {
            // rank stays lowest
        }
        name = name == null ? "" : name.toLowerCase(Locale.ROOT);
        boolean ip = name.startsWith("[") || name.matches("[0-9.]+") || name.contains(":");
        boolean domain = !ip && name.contains(".") && !name.endsWith(".local") && !name.endsWith(".lan") && !name.endsWith(".internal") && !name.endsWith(".home");
        boolean priv = ip ? isPrivateIp(name) : !domain;
        return (mainAdmin ? "2" : "1") + (domain ? "1" : "0") + (priv ? "0" : "1");
    }

    static boolean isPrivateIp(String n) {
        if (n.startsWith("10.") || n.startsWith("192.168.") || n.startsWith("169.254.") || n.startsWith("[fc") || n.startsWith("[fd") || n.startsWith("[fe80")) {
            return true;
        }
        if (n.startsWith("172.")) {
            try {
                int second = Integer.parseInt(n.split("\\.")[1]);
                return second >= 16 && second <= 31;
            } catch (RuntimeException ex) {
                return false;
            }
        }
        return false;
    }

    static boolean isLocal(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        return n.equals("localhost") || n.endsWith(".localhost") || n.startsWith("127.") || n.equals("0.0.0.0") || n.equals("[::1]") || n.equals("[::]")
                || n.equals("::1");
    }

    /** The sentence the test button shows. {@code template} has {0}-style places so it can be translated; {@code args} fill them. */
    public record Check(boolean ok, String template, String... args) {
        public String text() {
            String out = template;
            for (int i = 0; i < args.length; i++) {
                out = out.replace("{" + i + "}", args[i]);
            }
            return out;
        }
    }

    /** Same as {@link #test(String)} as one English sentence. */
    public static String check(String address) {
        return test(address).text();
    }

    /**
     * Asks the address itself (from this server, at most a few seconds) and says what came back. Only http and https,
     * no redirects are followed and nothing of the answer is kept.
     */
    public static Check test(String address) {
        String url = clean(address);
        if (url.isEmpty()) {
            return new Check(false, "This does not look like an address. Use the form https://paper.example.de");
        }
        try {
            HttpURLConnection c = (HttpURLConnection) URI.create(url + "/").toURL().openConnection();
            c.setConnectTimeout(3000);
            c.setReadTimeout(3000);
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent", "Dash address check");
            int code = c.getResponseCode();
            c.disconnect();
            return code < 500 ? new Check(true, "OK: {0} answered (HTTP {1}).", url, String.valueOf(code))
                    : new Check(false, "The address answered with an error (HTTP {0}).", String.valueOf(code));
        } catch (java.net.UnknownHostException ex) {
            return new Check(false, "This server cannot find that name. Check the spelling, and that the domain points to this machine.");
        } catch (java.net.SocketTimeoutException | java.net.ConnectException ex) {
            return new Check(false, "No answer. The port may be closed, or a firewall blocks it. Players outside your network may see the same.");
        } catch (java.io.IOException | RuntimeException ex) {
            return new Check(false, "The address could not be reached ({0}).", ex.getClass().getSimpleName());
        }
    }
}
