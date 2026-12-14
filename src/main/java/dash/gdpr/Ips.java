package dash.gdpr;

/** Address helpers for exports. Platform free. */
final class Ips {
    private Ips() {
    }

    /** 203.0.113.9 becomes 203.0.113.x, an IPv6 address keeps its first three groups. */
    static String mask(String ip) {
        String v = ip == null ? "" : ip.strip();
        if (v.startsWith("/")) {
            v = v.substring(1);
        }
        int colon = v.indexOf(':');
        if (colon >= 0 && v.indexOf(':', colon + 1) >= 0) {
            String[] parts = v.split(":");
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < Math.min(3, parts.length); i++) {
                out.append(parts[i]).append(':');
            }
            return out + ":x";
        }
        if (colon > 0) {
            v = v.substring(0, colon);
        }
        int dot = v.lastIndexOf('.');
        return dot > 0 ? v.substring(0, dot) + ".x" : v.isEmpty() ? v : "x";
    }
}
