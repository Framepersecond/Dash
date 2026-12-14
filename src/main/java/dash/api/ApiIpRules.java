package dash.api;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Source address allow-list of an API token: exact IPv4/IPv6 addresses and CIDR blocks. Only literal addresses are
 * accepted (never host names), so no DNS lookup is ever made while validating or matching.
 */
public final class ApiIpRules {

    public static final int MAX_ENTRIES = 16;

    private ApiIpRules() {
    }

    /** Result of {@link #parse}: the normalised entries, or the problem. */
    public record Parsed(List<String> entries, String problem) {
        public boolean ok() {
            return problem == null;
        }
    }

    /** Splits on commas, whitespace and semicolons; an empty input yields an empty (= any address) list. */
    public static Parsed parse(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null || raw.isBlank()) {
            return new Parsed(out, null);
        }
        for (String part : raw.trim().split("[,;\\s]+")) {
            if (part.isBlank()) {
                continue;
            }
            String normalized = normalize(part);
            if (normalized == null) {
                return new Parsed(List.of(), "\"" + clip(part) + "\" is not an IP address or CIDR block.");
            }
            if (!out.contains(normalized)) {
                out.add(normalized);
            }
            if (out.size() > MAX_ENTRIES) {
                return new Parsed(List.of(), "At most " + MAX_ENTRIES + " addresses are allowed.");
            }
        }
        return new Parsed(out, null);
    }

    /** True when the list is empty (any address) or {@code address} matches one entry. */
    public static boolean allows(List<String> entries, String address) {
        if (entries == null || entries.isEmpty()) {
            return true;
        }
        byte[] client = literal(address);
        if (client == null) {
            return false;
        }
        for (String entry : entries) {
            int slash = entry.indexOf('/');
            byte[] base = literal(slash < 0 ? entry : entry.substring(0, slash));
            if (base == null || base.length != client.length) {
                continue;
            }
            int bits;
            try {
                bits = slash < 0 ? base.length * 8 : Integer.parseInt(entry.substring(slash + 1));
            } catch (NumberFormatException ex) {
                continue;
            }
            if (bits < 0 || bits > base.length * 8) {
                continue;
            }
            if (prefixMatches(base, client, bits)) {
                return true;
            }
        }
        return false;
    }

    private static boolean prefixMatches(byte[] a, byte[] b, int bits) {
        int full = bits / 8;
        for (int i = 0; i < full; i++) {
            if (a[i] != b[i]) {
                return false;
            }
        }
        int rest = bits % 8;
        if (rest == 0) {
            return true;
        }
        int mask = (0xFF << (8 - rest)) & 0xFF;
        return (a[full] & mask) == (b[full] & mask);
    }

    private static String normalize(String part) {
        String text = part.trim().toLowerCase(Locale.ROOT);
        int slash = text.indexOf('/');
        String address = slash < 0 ? text : text.substring(0, slash);
        byte[] bytes = literal(address);
        if (bytes == null) {
            return null;
        }
        if (slash < 0) {
            return text;
        }
        try {
            int bits = Integer.parseInt(text.substring(slash + 1));
            if (bits < 0 || bits > bytes.length * 8) {
                return null;
            }
            return address + "/" + bits;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    /** Bytes of a literal IPv4/IPv6 address; null for anything else (host names are never resolved). */
    private static byte[] literal(String address) {
        if (address == null) {
            return null;
        }
        String text = address.trim();
        int zone = text.indexOf('%');
        if (zone >= 0) {
            text = text.substring(0, zone);
        }
        if (text.startsWith("[") && text.endsWith("]")) {
            text = text.substring(1, text.length() - 1);
        }
        boolean v4 = text.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}");
        boolean v6 = text.indexOf(':') >= 0 && text.matches("[0-9a-fA-F:.]{2,45}");
        if (!v4 && !v6) {
            return null;
        }
        try {
            byte[] bytes = InetAddress.getByName(text).getAddress();
            // ::ffff:1.2.3.4 is the same client as 1.2.3.4
            if (bytes.length == 16 && isV4Mapped(bytes)) {
                return new byte[] {bytes[12], bytes[13], bytes[14], bytes[15]};
            }
            return bytes;
        } catch (UnknownHostException ex) {
            return null;
        }
    }

    private static boolean isV4Mapped(byte[] b) {
        for (int i = 0; i < 10; i++) {
            if (b[i] != 0) {
                return false;
            }
        }
        return b[10] == (byte) 0xFF && b[11] == (byte) 0xFF;
    }

    private static String clip(String value) {
        return value.length() <= 40 ? value : value.substring(0, 40) + "...";
    }
}
