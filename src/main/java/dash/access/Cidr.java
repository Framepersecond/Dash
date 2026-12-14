package dash.access;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * One IPv4 or IPv6 network in CIDR notation ({@code 203.0.113.0/24}, {@code 2001:db8::/32}) or a single address
 * (= /32 or /128). IPv4-mapped IPv6 addresses ({@code ::ffff:192.0.2.1}) are treated as the IPv4 address, both in a
 * rule and in a checked address. Parsing never resolves host names: anything that is not an address literal is refused.
 *
 * <p>Platform free; identical in Dash, ForgeDash and FabricDash.</p>
 */
public final class Cidr {
    private static final Pattern IPV4 = Pattern.compile("^(25[0-5]|2[0-4]\\d|1?\\d?\\d)(\\.(25[0-5]|2[0-4]\\d|1?\\d?\\d)){3}$");
    private static final Pattern IPV6 = Pattern.compile("^[0-9a-fA-F:.]{2,45}$");

    private final byte[] network;
    private final int prefix;
    private final String text;

    private Cidr(byte[] network, int prefix) {
        this.prefix = prefix;
        this.network = mask(network, prefix);
        this.text = format(this.network) + "/" + prefix;
    }

    /** Parses {@code address[/prefix]}; throws {@link IllegalArgumentException} with a short English reason. */
    public static Cidr parse(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty()) {
            throw new IllegalArgumentException("empty entry");
        }
        String addressPart = value;
        Integer prefix = null;
        int slash = value.indexOf('/');
        if (slash >= 0) {
            addressPart = value.substring(0, slash).trim();
            String bits = value.substring(slash + 1).trim();
            if (!bits.matches("\\d{1,3}")) {
                throw new IllegalArgumentException("\"" + clip(value) + "\" has no valid prefix length");
            }
            prefix = Integer.parseInt(bits);
        }
        byte[] address = toBytes(addressPart);
        if (address == null) {
            throw new IllegalArgumentException("\"" + clip(value) + "\" is not an IP address or network");
        }
        int max = address.length * 8;
        int bits = prefix == null ? max : prefix;
        if (bits > max) {
            throw new IllegalArgumentException("\"" + clip(value) + "\": the prefix length must be 0-" + max);
        }
        // A mapped IPv6 rule written with a /96+ prefix means the same IPv4 network.
        if (address.length == 16 && isMapped(address) && prefix != null && bits >= 96) {
            byte[] v4 = new byte[4];
            System.arraycopy(address, 12, v4, 0, 4);
            return new Cidr(v4, bits - 96);
        }
        if (address.length == 16 && isMapped(address) && prefix == null) {
            byte[] v4 = new byte[4];
            System.arraycopy(address, 12, v4, 0, 4);
            return new Cidr(v4, 32);
        }
        return new Cidr(address, bits);
    }

    /**
     * Parses a list separated by commas, spaces or new lines. {@code #} starts a comment until the end of the line.
     * Every bad entry adds one message to {@code errors} (when given) and is skipped.
     */
    public static List<Cidr> parseList(String raw, List<String> errors) {
        List<Cidr> out = new ArrayList<>();
        if (raw == null) {
            return out;
        }
        for (String line : raw.split("\\r?\\n|\\r")) {
            int hash = line.indexOf('#');
            if (hash >= 0) {
                line = line.substring(0, hash);
            }
            for (String part : line.split("[,;\\s]+")) {
                if (part.isBlank()) {
                    continue;
                }
                try {
                    Cidr cidr = parse(part);
                    if (!out.contains(cidr)) {
                        out.add(cidr);
                    }
                } catch (IllegalArgumentException ex) {
                    if (errors != null) {
                        errors.add(ex.getMessage());
                    }
                }
            }
        }
        return out;
    }

    /** True when {@code ip} (an address literal, brackets and zone ids allowed) lies inside this network. */
    public boolean contains(String ip) {
        byte[] address = toBytes(stripDecoration(ip));
        if (address == null) {
            return false;
        }
        if (address.length == 16 && isMapped(address)) {
            byte[] v4 = new byte[4];
            System.arraycopy(address, 12, v4, 0, 4);
            address = v4;
        }
        if (address.length != network.length) {
            return false;
        }
        return java.util.Arrays.equals(mask(address, prefix), network);
    }

    /** True when any network of {@code list} contains {@code ip}. */
    public static boolean anyContains(List<Cidr> list, String ip) {
        for (Cidr cidr : list) {
            if (cidr.contains(ip)) {
                return true;
            }
        }
        return false;
    }

    public boolean isIpv6() {
        return network.length == 16;
    }

    public int prefix() {
        return prefix;
    }

    @Override
    public String toString() {
        return text;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Cidr c && c.text.equals(text);
    }

    @Override
    public int hashCode() {
        return text.hashCode();
    }

    // ------------------------------------------------------------------ helpers

    private static String stripDecoration(String raw) {
        if (raw == null) {
            return "";
        }
        String value = raw.trim();
        if (value.startsWith("[")) {
            int end = value.indexOf(']');
            value = end > 0 ? value.substring(1, end) : value.substring(1);
        }
        int zone = value.indexOf('%');
        if (zone > 0) {
            value = value.substring(0, zone);
        }
        return value;
    }

    /** Address literal to bytes (4 or 16), or null. Never performs a name lookup. */
    static byte[] toBytes(String raw) {
        String value = stripDecoration(raw);
        if (IPV4.matcher(value).matches()) {
            String[] parts = value.split("\\.");
            byte[] out = new byte[4];
            for (int i = 0; i < 4; i++) {
                out[i] = (byte) Integer.parseInt(parts[i]);
            }
            return out;
        }
        if (value.indexOf(':') < 0 || !IPV6.matcher(value).matches()) {
            return null;
        }
        try {
            // With a colon and only hex digits, colons and dots this is parsed as an IPv6 literal (no DNS lookup).
            byte[] out = InetAddress.getByName(value).getAddress();
            if (out.length == 4) {
                // the JDK folds ::ffff:a.b.c.d into an Inet4Address: keep the mapped form, contains() unfolds it
                byte[] mapped = new byte[16];
                mapped[10] = (byte) 0xFF;
                mapped[11] = (byte) 0xFF;
                System.arraycopy(out, 0, mapped, 12, 4);
                return mapped;
            }
            return out;
        } catch (Exception ex) {
            return null;
        }
    }

    private static boolean isMapped(byte[] a) {
        for (int i = 0; i < 10; i++) {
            if (a[i] != 0) {
                return false;
            }
        }
        return (a[10] & 0xFF) == 0xFF && (a[11] & 0xFF) == 0xFF;
    }

    private static byte[] mask(byte[] address, int prefix) {
        byte[] out = address.clone();
        for (int i = 0; i < out.length; i++) {
            int bitsLeft = prefix - i * 8;
            if (bitsLeft >= 8) {
                continue;
            }
            out[i] = bitsLeft <= 0 ? 0 : (byte) (out[i] & (0xFF << (8 - bitsLeft)));
        }
        return out;
    }

    private static String format(byte[] a) {
        if (a.length == 4) {
            return (a[0] & 0xFF) + "." + (a[1] & 0xFF) + "." + (a[2] & 0xFF) + "." + (a[3] & 0xFF);
        }
        try {
            String full = InetAddress.getByAddress(a).getHostAddress().toLowerCase(Locale.ROOT);
            return compress(full);
        } catch (Exception ex) {
            return "::";
        }
    }

    /** Shortens the JDK's full IPv6 form (1:0:0:0:0:0:0:0) to the usual one (1::). */
    private static String compress(String full) {
        String[] groups = full.split(":");
        int bestStart = -1;
        int bestLen = 0;
        for (int i = 0; i < groups.length; ) {
            if (groups[i].equals("0")) {
                int j = i;
                while (j < groups.length && groups[j].equals("0")) {
                    j++;
                }
                if (j - i > bestLen && j - i > 1) {
                    bestStart = i;
                    bestLen = j - i;
                }
                i = j;
            } else {
                i++;
            }
        }
        if (bestStart < 0) {
            return full;
        }
        String left = String.join(":", java.util.Arrays.copyOfRange(groups, 0, bestStart));
        String right = String.join(":", java.util.Arrays.copyOfRange(groups, bestStart + bestLen, groups.length));
        return left + "::" + right;
    }

    private static String clip(String value) {
        String v = value.replaceAll("\\p{Cntrl}", "?");
        return v.length() > 60 ? v.substring(0, 60) + "..." : v;
    }
}
