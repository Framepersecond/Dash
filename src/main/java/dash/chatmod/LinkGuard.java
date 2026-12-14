package dash.chatmod;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Link protection: finds web addresses, invite links and IP addresses in a message and decides which ones are allowed.
 * Reads the light text of {@link Normalizer} (lower case, look-alikes mapped). Bare domains only count when they end in a
 * well-known top-level domain (so "e.g.", "yes.me" or "version 1.2.3" are not links); an address with a scheme or "www." always
 * counts. Obfuscations "example[.]com", "example(dot)com" and "example dot com" are undone first. An allow-listed domain also
 * allows its sub-domains, never look-alikes ("evil-example.com", "example.com.evil.ru", "example.com@evil.ru"). Platform free.
 */
public final class LinkGuard {
    public enum Kind { LINK, INVITE, IP }

    public record Finding(Kind kind, String text) {
    }

    /** Which kinds to look for and which hosts are fine. */
    public record Settings(boolean links, boolean invites, boolean ips, Set<String> allowed) {
        public Settings {
            allowed = Set.copyOf(allowed == null ? Set.of() : allowed);
        }
    }

    private static final String TLDS = "com|net|org|de|io|gg|xyz|info|biz|ru|cn|tk|ml|ga|cf|gq|uk|eu|fr|nl|pl|br|top|club|online|site|store|shop|app|dev"
            + "|link|live|cc|tv|co|ly|ws|fun|pro|vip|win|gl|tech|cloud|world|network|games|gaming|host|space|click|icu|buzz|rest|lol";
    private static final Pattern DOMAIN = Pattern.compile(
            "(?<![a-z0-9._-])((?:https?://)?(?:[a-z0-9._%+-]{1,40}@)?(?:www\\.)?((?:[a-z0-9](?:[a-z0-9-]{0,40}[a-z0-9])?\\.){1,6}(?:" + TLDS + ")))"
                    + "(?![a-z0-9-])(?::\\d{1,5})?(?:/[^\\s]*)?");
    private static final Pattern SCHEME_HOST = Pattern.compile("(?<![a-z0-9])(?:https?|ftp)://(?:[a-z0-9._%+-]{1,40}@)?([a-z0-9.-]{1,80})(?::\\d{1,5})?(?:/[^\\s]*)?");
    private static final Pattern INVITE = Pattern.compile(
            "(?<![a-z0-9])(?:discord\\s?\\.\\s?gg|discord(?:app)?\\s?\\.\\s?com\\s?/\\s?invite|dsc\\s?\\.\\s?gg|invite\\s?\\.\\s?gg|t\\s?\\.\\s?me|wa\\s?\\.\\s?me|chat\\s?\\.\\s?whatsapp\\s?\\.\\s?com|bit\\s?\\.\\s?ly|tinyurl\\s?\\.\\s?com)\\s?/?\\s?[a-z0-9_-]{0,32}");
    private static final Pattern IPV4 = Pattern.compile(
            "(?<![0-9.])((?:25[0-5]|2[0-4]\\d|1?\\d?\\d)\\s?\\.\\s?(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)\\s?\\.\\s?(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)\\s?\\.\\s?(?:25[0-5]|2[0-4]\\d|1?\\d?\\d))(?![0-9])(?::\\d{1,5})?");
    private static final Pattern BRACKET_DOT = Pattern.compile("\\s?[\\[({<]\\s?(?:\\.|dot|punkt)\\s?[\\])}>]\\s?");
    private static final Pattern SPOKEN_DOT = Pattern.compile("(?<=[a-z0-9])\\s(?:dot|punkt)\\s(?=(?:" + TLDS + ")(?![a-z0-9]))");
    private static final Pattern SPOKEN_IP_DOT = Pattern.compile("(?<=\\d)\\s?(?:dot|punkt)\\s?(?=\\d)");

    private final Settings settings;

    public LinkGuard(Settings settings) {
        this.settings = settings;
    }

    /** All findings that are not allowed by the settings (empty = fine). */
    public List<Finding> scan(String lightText) {
        List<Finding> out = new ArrayList<>(1);
        if (lightText == null || lightText.length() < 4) {
            return out;
        }
        String text = lightText.length() > Normalizer.MAX_ANALYSED_CHARS ? lightText.substring(0, Normalizer.MAX_ANALYSED_CHARS) : lightText;
        text = SPOKEN_IP_DOT.matcher(text).replaceAll(".");
        text = BRACKET_DOT.matcher(text).replaceAll(".");
        text = SPOKEN_DOT.matcher(text).replaceAll(".");
        Set<String> seen = new LinkedHashSet<>();
        if (settings.invites()) {
            Matcher m = INVITE.matcher(text);
            while (m.find() && out.size() < 5) {
                String found = m.group().replaceAll("\\s", "");
                if (seen.add(found)) {
                    out.add(new Finding(Kind.INVITE, found));
                }
            }
        }
        if (settings.ips()) {
            Matcher m = IPV4.matcher(text);
            while (m.find() && out.size() < 5) {
                String found = m.group(1).replaceAll("\\s", "");
                if (seen.add(found)) {
                    out.add(new Finding(Kind.IP, found));
                }
            }
        }
        if (settings.links()) {
            Matcher scheme = SCHEME_HOST.matcher(text);
            while (scheme.find() && out.size() < 5) {
                String host = scheme.group(1).replaceAll("^\\.+|\\.+$", "");
                if (!host.isEmpty() && !allowed(host) && !isInvite(host) && !isIp(host) && seen.add(host)) {
                    out.add(new Finding(Kind.LINK, host));
                }
            }
            Matcher m = DOMAIN.matcher(text);
            while (m.find() && out.size() < 5) {
                String host = m.group(2);
                if (isInvite(m.group(1).replaceAll("^https?://", "")) || allowed(host)) {
                    continue;
                }
                // "name@host": the mailbox part is not the target; the host is what counts
                if (seen.add(host)) {
                    out.add(new Finding(Kind.LINK, host));
                }
            }
        }
        return out;
    }

    private boolean isInvite(String hostAndPath) {
        return settings.invites() && INVITE.matcher(hostAndPath).lookingAt();
    }

    private static boolean isIp(String host) {
        return IPV4.matcher(host).matches();
    }

    /** True when the host equals an allowed domain or is a sub-domain of one. */
    public boolean allowed(String host) {
        String h = host.toLowerCase(Locale.ROOT);
        for (String allowedDomain : settings.allowed()) {
            if (h.equals(allowedDomain) || h.endsWith("." + allowedDomain)) {
                return true;
            }
        }
        return false;
    }

    /** One entry per line or comma separated: bare domains ("example.com"), no scheme or path; invalid entries are dropped. */
    public static Set<String> parseAllowList(String text) {
        Set<String> out = new LinkedHashSet<>();
        if (text == null) {
            return out;
        }
        for (String part : text.split("[\\s,;]+")) {
            String d = part.toLowerCase(Locale.ROOT).replaceFirst("^https?://", "").replaceFirst("^www\\.", "");
            int slash = d.indexOf('/');
            if (slash >= 0) {
                d = d.substring(0, slash);
            }
            if (d.matches("(?:[a-z0-9](?:[a-z0-9-]{0,60}[a-z0-9])?\\.)+[a-z]{2,24}") && out.size() < 100) {
                out.add(d);
            }
        }
        return out;
    }
}
