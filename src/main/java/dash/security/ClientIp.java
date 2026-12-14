package dash.security;

import com.sun.net.httpserver.HttpExchange;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Resolves the browser's IP address for audit logs, login rate limits and session display.
 *
 * <p>Behind a reverse proxy (nginx, Traefik, Caddy, Docker networks, Cloudflare Tunnel) the socket peer is the
 * proxy, so every request would look like it came from the same internal address. In {@link Mode#AUTO} the
 * forwarding headers are only believed when the socket peer itself is a loopback or private address, i.e. a
 * proxy the server operator runs; a client connecting directly from the internet can never spoof its address.
 * Within an {@code X-Forwarded-For} chain the right-most public address wins, because everything to its left
 * was supplied by the client.</p>
 *
 * <p>This file is identical in Dash, ForgeDash and FabricDash.</p>
 */
public final class ClientIp {

    /** {@code auto}: trust forwarding headers from private/loopback peers; {@code forwarded}: always; {@code direct}: never. */
    public enum Mode { AUTO, FORWARDED, DIRECT }

    private static final Pattern IPV4 = Pattern.compile("^(25[0-5]|2[0-4]\\d|1?\\d?\\d)(\\.(25[0-5]|2[0-4]\\d|1?\\d?\\d)){3}$");
    private static final Pattern IPV6 = Pattern.compile("^[0-9a-fA-F:.]{2,45}$");

    private ClientIp() {
    }

    public static Mode mode(String configured, boolean legacyTrustForwarded) {
        if (legacyTrustForwarded) {
            return Mode.FORWARDED;
        }
        String value = configured == null ? "" : configured.trim().toLowerCase(Locale.ROOT);
        return switch (value) {
            case "direct", "off", "false", "none" -> Mode.DIRECT;
            case "forwarded", "proxy", "true", "always" -> Mode.FORWARDED;
            default -> Mode.AUTO;
        };
    }

    public static String resolve(HttpExchange exchange, Mode mode) {
        return resolve(exchange, mode, ClientIp::isTrustedProxy);
    }

    /**
     * Like {@link #resolve(HttpExchange, Mode)} with an explicit trusted-proxy rule (the panel's configured
     * {@code proxy.trusted-proxies} list): forwarding headers are only believed when the socket peer is trusted, and the
     * {@code X-Forwarded-For} chain is walked right to left skipping trusted proxies.
     */
    public static String resolve(HttpExchange exchange, Mode mode, Predicate<String> trusted) {
        String direct = "";
        try {
            if (exchange != null && exchange.getRemoteAddress() != null && exchange.getRemoteAddress().getAddress() != null) {
                direct = exchange.getRemoteAddress().getAddress().getHostAddress();
            }
        } catch (Exception ignored) {
        }
        return resolve(direct, exchange == null ? name -> "" : name -> header(exchange, name), mode, trusted);
    }

    /** The resolution rule on plain values: {@code direct} is the socket peer, {@code headers} answers request headers. */
    public static String resolve(String peer, Function<String, String> headers, Mode mode, Predicate<String> trusted) {
        String direct = clean(peer);
        Predicate<String> isTrusted = trusted == null ? ClientIp::isTrustedProxy : trusted;
        if (mode == Mode.DIRECT || headers == null) {
            return direct;
        }
        if (mode == Mode.AUTO && !isTrusted.test(direct)) {
            return direct;
        }
        // CF-Connecting-IP is only believed when the hop that reached our proxy is Cloudflare itself (or when no
        // forwarding chain exists at all, e.g. a local cloudflared tunnel). A generic nginx/Caddy/Traefik passes the
        // header through unchanged, so trusting it first let any client pick its own address (allow-list bypass).
        String cloudflare = clean(value(headers, "CF-Connecting-IP"));
        List<String> chain = new ArrayList<>();
        for (String part : value(headers, "X-Forwarded-For").split(",")) {
            String ip = clean(part);
            if (!ip.isEmpty()) {
                chain.add(ip);
            }
        }
        if (chain.isEmpty()) {
            for (String element : value(headers, "Forwarded").split("[,;]")) {
                String pair = element.trim();
                if (pair.toLowerCase(Locale.ROOT).startsWith("for=")) {
                    String ip = clean(pair.substring(4));
                    if (!ip.isEmpty()) {
                        chain.add(ip);
                    }
                }
            }
        }
        String fromChain = "";
        for (int i = chain.size() - 1; i >= 0; i--) {
            if (!isTrusted.test(chain.get(i))) {
                fromChain = chain.get(i);
                break;
            }
        }
        if (fromChain.isEmpty() && !chain.isEmpty()) {
            fromChain = chain.get(0);
        }
        if (!fromChain.isEmpty()) {
            return !cloudflare.isEmpty() && isCloudflare(fromChain) ? cloudflare : fromChain;
        }
        if (!cloudflare.isEmpty()) {
            return cloudflare;
        }
        String realIp = clean(value(headers, "X-Real-IP"));
        return realIp.isEmpty() ? direct : realIp;
    }

    private static String value(Function<String, String> headers, String name) {
        String v = headers.apply(name);
        return v == null ? "" : v;
    }

    /**
     * Rate-limit key for an address: IPv6 clients usually control a whole /64, so each address in it would otherwise
     * get its own fresh budget. IPv4 addresses are returned unchanged.
     */
    public static String bucket(String ip) {
        String value = clean(ip);
        if (value.isEmpty()) {
            return ip == null ? "" : ip; // not an address (e.g. a name): leave the key as it is
        }
        if (value.indexOf(':') < 0) {
            return value;
        }
        try {
            byte[] b = InetAddress.getByName(value).getAddress();
            if (b.length != 16) {
                return value;
            }
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < 8; i += 2) {
                out.append(Integer.toHexString(((b[i] & 0xFF) << 8) | (b[i + 1] & 0xFF))).append(':');
            }
            return out.append(":/64").toString();
        } catch (Exception ignored) {
            return value;
        }
    }

    /** Published Cloudflare edge ranges (https://www.cloudflare.com/ips/). */
    private static final String[] CLOUDFLARE_RANGES = {
            "173.245.48.0/20", "103.21.244.0/22", "103.22.200.0/22", "103.31.4.0/22", "141.101.64.0/18",
            "108.162.192.0/18", "190.93.240.0/20", "188.114.96.0/20", "197.234.240.0/22", "198.41.128.0/17",
            "162.158.0.0/15", "104.16.0.0/13", "104.24.0.0/14", "172.64.0.0/13", "131.0.72.0/22",
            "2400:cb00::/32", "2606:4700::/32", "2803:f800::/32", "2405:b500::/32", "2405:8100::/32",
            "2a06:98c0::/29", "2c0f:f248::/32"
    };

    /** True when {@code ip} belongs to a Cloudflare edge network. */
    public static boolean isCloudflare(String ip) {
        if (ip == null || ip.isEmpty() || !(IPV4.matcher(ip).matches() || (ip.indexOf(':') >= 0 && IPV6.matcher(ip).matches()))) {
            return false;
        }
        try {
            byte[] address = InetAddress.getByName(ip).getAddress();
            for (String range : CLOUDFLARE_RANGES) {
                int slash = range.indexOf('/');
                byte[] net = InetAddress.getByName(range.substring(0, slash)).getAddress();
                int bits = Integer.parseInt(range.substring(slash + 1));
                if (net.length != address.length) {
                    continue;
                }
                boolean match = true;
                for (int i = 0; i < bits && match; i++) {
                    int mask = 0x80 >>> (i % 8);
                    match = (address[i / 8] & mask) == (net[i / 8] & mask);
                }
                if (match) {
                    return true;
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    /** Loopback, RFC 1918, link-local, CGNAT and IPv6 unique-local addresses: networks an operator controls. */
    public static boolean isTrustedProxy(String ip) {
        if (ip == null || ip.isEmpty() || !(IPV4.matcher(ip).matches() || (ip.indexOf(':') >= 0 && IPV6.matcher(ip).matches()))) {
            return false;
        }
        try {
            InetAddress address = InetAddress.getByName(ip);
            if (address.isLoopbackAddress() || address.isSiteLocalAddress() || address.isLinkLocalAddress() || address.isAnyLocalAddress()) {
                return true;
            }
            byte[] b = address.getAddress();
            if (b.length == 4) {
                return (b[0] & 0xFF) == 100 && (b[1] & 0xC0) == 64;
            }
            return (b[0] & 0xFE) == 0xFC;
        } catch (Exception ignored) {
            return false;
        }
    }

    /** An IP literal without port, brackets or quotes, or "" when the value is not an address. */
    public static String clean(String raw) {
        if (raw == null) {
            return "";
        }
        String value = raw.trim();
        while (value.length() > 1 && (value.startsWith("\"") && value.endsWith("\"") || value.startsWith("'") && value.endsWith("'"))) {
            value = value.substring(1, value.length() - 1).trim();
        }
        if (value.startsWith("/")) {
            value = value.substring(1);
        }
        if (value.startsWith("[")) {
            int end = value.indexOf(']');
            value = end > 0 ? value.substring(1, end) : value.substring(1);
        } else if (value.indexOf(':') > 0 && value.indexOf(':') == value.lastIndexOf(':')) {
            value = value.substring(0, value.indexOf(':'));
        }
        int zone = value.indexOf('%');
        if (zone > 0) {
            value = value.substring(0, zone);
        }
        if (value.toLowerCase(Locale.ROOT).startsWith("::ffff:") && IPV4.matcher(value.substring(7)).matches()) {
            value = value.substring(7);
        }
        if (IPV4.matcher(value).matches()) {
            return value;
        }
        return value.indexOf(':') >= 0 && IPV6.matcher(value).matches() ? value.toLowerCase(Locale.ROOT) : "";
    }

    private static String header(HttpExchange exchange, String name) {
        String value = exchange.getRequestHeaders() == null ? null : exchange.getRequestHeaders().getFirst(name);
        return value == null ? "" : value;
    }
}
