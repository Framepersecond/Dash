package dash.sessions;

import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;

/**
 * What the panel can tell about a browser from its User-Agent (family only, never versions, so an update does not look
 * like a new device) and the coarse device fingerprint used for new-device detection. Platform free.
 */
public record DeviceInfo(String browser, String os, String type) {

    public String label() {
        return browser + " on " + os;
    }

    /** Material icon name that matches the device type. */
    public String icon() {
        return switch (type) {
            case "Mobile" -> "smartphone";
            case "Tablet" -> "tablet";
            case "Tool" -> "terminal";
            default -> "computer";
        };
    }

    public static DeviceInfo parse(String userAgent) {
        String ua = userAgent == null ? "" : userAgent;
        String lower = ua.toLowerCase(Locale.ROOT);
        String browser;
        boolean tool = false;
        if (lower.contains("edg/") || lower.contains("edga/") || lower.contains("edgios/") || lower.contains("edge/")) {
            browser = "Edge";
        } else if (lower.contains("opr/") || lower.contains("opera")) {
            browser = "Opera";
        } else if (lower.contains("vivaldi")) {
            browser = "Vivaldi";
        } else if (lower.contains("firefox/") || lower.contains("fxios/")) {
            browser = "Firefox";
        } else if (lower.contains("samsungbrowser")) {
            browser = "Samsung Internet";
        } else if (lower.contains("crios/") || lower.contains("chrome/") || lower.contains("chromium/")) {
            browser = "Chrome";
        } else if (lower.contains("safari/") && lower.contains("version/")) {
            browser = "Safari";
        } else if (lower.startsWith("curl/")) {
            browser = "curl";
            tool = true;
        } else if (lower.contains("python-requests") || lower.contains("python-urllib") || lower.contains("aiohttp")) {
            browser = "Python";
            tool = true;
        } else if (lower.contains("java/") || lower.contains("java-http-client")) {
            browser = "Java";
            tool = true;
        } else if (lower.startsWith("go-http-client")) {
            browser = "Go";
            tool = true;
        } else if (lower.contains("okhttp")) {
            browser = "OkHttp";
            tool = true;
        } else if (lower.contains("postman")) {
            browser = "Postman";
            tool = true;
        } else if (lower.startsWith("mozilla/")) {
            browser = "Browser";
        } else {
            browser = "Unknown browser";
        }
        String os;
        boolean ios = lower.contains("iphone") || lower.contains("ipad") || lower.contains("ipod");
        if (lower.contains("windows")) {
            os = "Windows";
        } else if (lower.contains("android")) {
            os = "Android";
        } else if (ios) {
            os = "iOS";
        } else if (lower.contains("cros")) {
            os = "ChromeOS";
        } else if (lower.contains("mac os x") || lower.contains("macintosh")) {
            os = "macOS";
        } else if (lower.contains("linux") || lower.contains("x11")) {
            os = "Linux";
        } else {
            os = "Unknown OS";
        }
        String type;
        if (tool) {
            type = "Tool";
        } else if (lower.contains("ipad") || (lower.contains("android") && !lower.contains("mobile"))) {
            type = "Tablet";
        } else if (lower.contains("mobi") || lower.contains("iphone") || lower.contains("ipod")) {
            type = "Mobile";
        } else {
            type = "Desktop";
        }
        return new DeviceInfo(browser, os, type);
    }

    /**
     * Coarse network part of an address: the /24 of an IPv4 address, the /48 of an IPv6 address; "unknown" for anything
     * else. Never resolves names.
     */
    public static String coarseIp(String ip) {
        if (ip == null) {
            return "unknown";
        }
        String text = ip.trim();
        if (text.startsWith("[") && text.endsWith("]")) {
            text = text.substring(1, text.length() - 1);
        }
        int zone = text.indexOf('%');
        if (zone > 0) {
            text = text.substring(0, zone);
        }
        if (text.isEmpty() || text.length() > 45 || !text.matches("[0-9a-fA-F:.]+")) {
            return "unknown";
        }
        if (text.indexOf(':') < 0) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})").matcher(text);
            if (!m.matches()) {
                return "unknown";
            }
            int[] octets = new int[4];
            for (int i = 0; i < 4; i++) {
                octets[i] = Integer.parseInt(m.group(i + 1));
                if (octets[i] > 255) {
                    return "unknown";
                }
            }
            return octets[0] + "." + octets[1] + "." + octets[2] + ".0/24";
        }
        try {
            // A literal with colons is never resolved through DNS.
            byte[] raw = InetAddress.getByName(text).getAddress();
            if (raw.length == 4) {
                return (raw[0] & 255) + "." + (raw[1] & 255) + "." + (raw[2] & 255) + ".0/24";
            }
            return String.format("%x:%x:%x::/48", ((raw[0] & 255) << 8) | (raw[1] & 255), ((raw[2] & 255) << 8) | (raw[3] & 255),
                    ((raw[4] & 255) << 8) | (raw[5] & 255));
        } catch (java.net.UnknownHostException | RuntimeException ex) {
            return "unknown";
        }
    }

    /** Hash of user + browser family + system family + coarse address; stored instead of any of these values. */
    public static String fingerprint(String user, String userAgent, String ip) {
        DeviceInfo info = parse(userAgent);
        String basis = (user == null ? "" : user.toLowerCase(Locale.ROOT)) + "|" + info.browser() + "|" + info.os() + "|" + coarseIp(ip);
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(basis.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
