package dash.web.adp;

import dash.web.M3;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Building blocks of the "people and world" admin pages (players, profile, settings, plugins, teleport, chat moderation).
 * Platform free: the pages hand in plain values and get markup back. Styles and scripts are real files below
 * {@code web/adm/} in the jar, read once and put into the page, so no giant script string lives in Java.
 * Every value that can come from a player, a file or a form goes through {@link #esc}.
 */
public final class AdpUi {
    private static final Map<String, String> FILES = new ConcurrentHashMap<>();

    private AdpUi() {
    }

    // ------------------------------------------------------------------ assets

    /** The text of a resource below {@code web/adm/} (empty when the file is missing). Read once. */
    public static String file(String name) {
        return FILES.computeIfAbsent(name, n -> {
            try (InputStream in = AdpUi.class.getClassLoader().getResourceAsStream("web/adm/" + n)) {
                return in == null ? "" : new String(in.readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException ex) {
                return "";
            }
        });
    }

    /** One {@code <style>} with the shared base sheet and the given page sheets. */
    public static String styles(String... pageSheets) {
        StringBuilder b = new StringBuilder("<style>").append(file("adp-base.css"));
        for (String s : pageSheets) {
            b.append('\n').append(file(s));
        }
        return b.append("</style>").toString();
    }

    /** The page script as an inline {@code <script>} (the shared helpers come first). */
    public static String script(String page) {
        return "<script>" + file("adp-core.js") + "\n" + file(page) + "</script>";
    }

    // ------------------------------------------------------------------ small pieces

    public static String esc(String text) {
        return M3.esc(text);
    }

    public static String icon(String name) {
        return "<span class=\"material-symbols-rounded\" aria-hidden=\"true\">" + name + "</span>";
    }

    /** A status chip: tone ok | warn | err | info | primary | tertiary | neutral. */
    public static String chip(String text, String tone, String icon) {
        return "<span class=\"adp-chip\" data-tone=\"" + esc(tone) + "\">" + (icon == null || icon.isEmpty() ? "" : icon(icon)) + "<span>" + esc(text) + "</span></span>";
    }

    /**
     * The face of a player inside an organic shape, with the online dot. The face is filled in by the panel runtime
     * ({@code m3.heads}); until it arrives the initial shows. {@code big} makes a 72 px version for hero bands.
     */
    public static String avatar(String name, String uuid, boolean online, int size) {
        String[] pal = M3.AV[Math.floorMod(M3.indexFor(name), M3.AV.length)];
        String letter = name == null || name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase(Locale.ROOT);
        int face = Math.round(size * 0.5f);
        return "<span class=\"adp-av\" style=\"--sz:" + size + "px;--face:" + face + "px;--avc:" + pal[1] + "\">"
                + M3.shapeSvg(M3.indexFor(name), size, pal[0], "position:absolute;inset:0")
                + "<span class=\"adp-av-l\">" + esc(letter) + "</span>"
                + "<img class=\"adp-av-i\" data-m3-head=\"" + esc(name) + "\" data-m3-uuid=\"" + esc(uuid) + "\" data-m3-size=\"" + Math.max(32, face * 2) + "\" alt=\"\">"
                + (online ? "<span class=\"adp-av-dot\" data-on></span>" : "<span class=\"adp-av-dot\"></span>") + "</span>";
    }

    /** A stat tile: big value, label, optional icon and tone. */
    /** A tile whose value is a duration (written in the reader's language by the page script). */
    public static String tileDur(String icon, long millis, String label, String tone) {
        return "<div class=\"adp-tile\" data-tone=\"" + esc(tone == null ? "" : tone) + "\">" + (icon == null ? "" : icon(icon))
                + "<b class=\"adp-dur\" data-ms=\"" + Math.max(0, millis) + "\">" + esc(span(millis)) + "</b><span>" + esc(label) + "</span></div>";
    }

    public static String tile(String icon, String value, String label, String tone) {
        return "<div class=\"adp-tile\" data-tone=\"" + esc(tone == null ? "" : tone) + "\">" + (icon == null ? "" : icon(icon))
                + "<b data-count>" + esc(value) + "</b><span>" + esc(label) + "</span></div>";
    }

    /**
     * The header band: an icon on an organic shape, the page's one-sentence status and the primary action, with
     * decorative shapes in the page's tonal role (role: primary | secondary | tertiary | warn | error).
     * {@code sentence}, {@code extraHtml}, {@code actionsHtml} and {@code tilesHtml} are markup: the caller escapes every value.
     */
    public static String hero(String role, String icon, String title, String sentence, String extraHtml, String actionsHtml, String tilesHtml) {
        return "<section class=\"adp-hero\" data-role=\"" + esc(role) + "\"><div class=\"adp-hero-art\" aria-hidden=\"true\">"
                + M3.shapeSvg(1, 220, "var(--hb)", "position:absolute;right:-60px;top:-70px;width:220px;height:220px;animation:adp-spin 60s linear infinite")
                + M3.shapeSvg(3, 150, "var(--hb)", "position:absolute;right:210px;bottom:-60px;width:150px;height:150px;opacity:.6;animation:adp-spin 80s linear infinite reverse")
                + "</div><div class=\"adp-hero-main\"><div class=\"adp-hero-badge\">" + M3.shapeIcon(0, 56, "var(--hb2)", "var(--hbi)", icon, 28, true)
                + "</div><div class=\"adp-hero-text\"><h2>" + esc(title) + "</h2><p>" + sentence + "</p>" + (extraHtml == null ? "" : extraHtml)
                + (actionsHtml == null || actionsHtml.isEmpty() ? "" : "<div class=\"adp-hero-actions\">" + actionsHtml + "</div>") + "</div></div>"
                + (tilesHtml == null || tilesHtml.isEmpty() ? "" : "<div class=\"adp-tiles\">" + tilesHtml + "</div>") + "</section>";
    }

    /** An empty state: shapes, one sentence, an optional action. */
    public static String empty(String icon, String title, String body, String actionHtml) {
        return "<div class=\"adp-empty\"><div class=\"adp-empty-art\" aria-hidden=\"true\">"
                + M3.shapeSvg(1, 96, "var(--sc2)", "position:absolute;inset:0;width:96px;height:96px")
                + M3.shapeSvg(3, 56, "var(--pc)", "position:absolute;right:-8px;top:-6px;width:56px;height:56px")
                + "<span class=\"material-symbols-rounded\">" + icon + "</span></div><b>" + esc(title) + "</b>"
                + (body == null || body.isEmpty() ? "" : "<p>" + esc(body) + "</p>") + (actionHtml == null ? "" : actionHtml) + "</div>";
    }

    /** "3 h ago" style text for a past time. */
    public static String ago(long millis, long now) {
        long diff = Math.max(0, now - millis);
        long minutes = diff / 60_000L;
        if (minutes < 1) {
            return "just now";
        }
        if (minutes < 60) {
            return minutes + (minutes == 1 ? " minute ago" : " minutes ago");
        }
        long hours = minutes / 60;
        if (hours < 24) {
            return hours + (hours == 1 ? " hour ago" : " hours ago");
        }
        long days = hours / 24;
        if (days < 7) {
            return days + (days == 1 ? " day ago" : " days ago");
        }
        if (days < 60) {
            return days / 7 + (days / 7 == 1 ? " week ago" : " weeks ago");
        }
        if (days < 730) {
            return days / 30 + " months ago";
        }
        return days / 365 + " years ago";
    }

    /** A duration in milliseconds as "2d 4h", "5h 12m", "7m" or "under a minute". */
    public static String span(long millis) {
        long minutes = Math.max(0, millis) / 60_000L;
        if (minutes < 1) {
            return "<1 min";
        }
        long days = minutes / 1440;
        long hours = (minutes % 1440) / 60;
        long mins = minutes % 60;
        if (days >= 365) {
            long years = days / 365;
            long rest = days % 365;
            return years + " y" + (rest > 0 ? " " + rest + " d" : "");
        }
        if (days > 0) {
            return days + " d" + (hours > 0 ? " " + hours + " h" : "");
        }
        if (hours > 0) {
            return hours + " h" + (mins > 0 ? " " + mins + " min" : "");
        }
        return mins + " min";
    }

    /**
     * A duration as an element the page script can write in the language of the reader: the text inside is the English form
     * (what {@link #span} returns), {@code data-ms} carries the value.
     */
    public static String dur(long millis) {
        return "<span class=\"adp-dur\" data-ms=\"" + Math.max(0, millis) + "\">" + esc(span(millis)) + "</span>";
    }

    /** Masks the host part of an address: {@code 192.168.xxx.xxx}. */
    public static String maskIp(String ip) {
        if (ip == null || ip.isBlank()) {
            return "Unknown";
        }
        String[] parts = ip.split("\\.");
        if (parts.length == 4) {
            return parts[0] + "." + parts[1] + ".xxx.xxx";
        }
        int colon = ip.indexOf(':');
        if (colon > 0) {
            int second = ip.indexOf(':', colon + 1);
            return (second > 0 ? ip.substring(0, second) : ip.substring(0, colon)) + ":xxxx:…";
        }
        return ip;
    }

    /** An address that shows masked until the page's "Show IPs" switch is on. */
    public static String ipSpan(String ip) {
        if (ip == null || ip.isBlank()) {
            return "";
        }
        return "<span class=\"adp-ip\"><span class=\"adp-ip-mask\">" + esc(maskIp(ip)) + "</span><span class=\"adp-ip-full\">" + esc(ip) + "</span></span>";
    }

    public static String enc(String text) {
        return java.net.URLEncoder.encode(text == null ? "" : text, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
