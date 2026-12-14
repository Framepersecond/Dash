package dash.sessions;

import dash.security.ClientIp;

import java.util.Locale;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * The country of a sign-in, without asking anybody: only the {@code CF-IPCountry} header that Cloudflare adds is used, and
 * only when the request really came through Cloudflare (the socket peer is a Cloudflare edge address, or the panel trusts
 * its proxy and the last untrusted hop of the forwarding chain is Cloudflare, or a local {@code cloudflared} tunnel set
 * {@code CF-Connecting-IP} without a chain). Anything else gives "" (the panel then reports new devices only). No address
 * is ever sent to a third party. Platform free, identical in Dash, ForgeDash, FabricDash and NeoDash.
 */
public final class LoginCountry {

    private LoginCountry() {
    }

    /** A two-letter country code in upper case, or "" (unknown, Tor {@code T1}, Cloudflare's {@code XX}, garbage). */
    public static String clean(String raw) {
        if (raw == null) {
            return "";
        }
        String value = raw.trim().toUpperCase(Locale.ROOT);
        if (value.length() != 2 || value.charAt(0) < 'A' || value.charAt(0) > 'Z' || value.charAt(1) < 'A' || value.charAt(1) > 'Z') {
            return "";
        }
        return value.equals("XX") || value.equals("T1") ? "" : value;
    }

    /**
     * The country for a request: {@code peer} is the socket peer, {@code headers} answers request headers, {@code mode} and
     * {@code trusted} are the panel's own client-address rules ({@code proxy.client-ip}, {@code proxy.trusted-proxies}).
     */
    public static String resolve(String peer, Function<String, String> headers, ClientIp.Mode mode, Predicate<String> trusted) {
        if (headers == null) {
            return "";
        }
        String country = clean(headers.apply("CF-IPCountry"));
        if (country.isEmpty()) {
            return "";
        }
        String direct = ClientIp.clean(peer);
        if (ClientIp.isCloudflare(direct)) {
            return country; // Cloudflare connects to the panel itself and always overwrites the header
        }
        Predicate<String> isTrusted = trusted == null ? ClientIp::isTrustedProxy : trusted;
        if (mode == null || mode == ClientIp.Mode.DIRECT || mode == ClientIp.Mode.AUTO && !isTrusted.test(direct)) {
            return ""; // the headers come from the client itself
        }
        String chain = headers.apply("X-Forwarded-For");
        if (chain == null || chain.isBlank()) {
            String tunnel = ClientIp.clean(headers.apply("CF-Connecting-IP"));
            return tunnel.isEmpty() ? "" : country; // cloudflared on this host: no chain, Cloudflare's own header
        }
        String[] parts = chain.split(",");
        for (int i = parts.length - 1; i >= 0; i--) {
            String hop = ClientIp.clean(parts[i]);
            if (hop.isEmpty() || isTrusted.test(hop)) {
                continue;
            }
            return ClientIp.isCloudflare(hop) ? country : "";
        }
        return "";
    }
}
