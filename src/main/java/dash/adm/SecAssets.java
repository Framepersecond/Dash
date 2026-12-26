package dash.adm;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;

/**
 * Styles and scripts of the security pages (Security, Security check, Sessions, IP allow-list, Secret rotation, Audit
 * integrity, Audit log, AI access, GDPR, Users, Permissions, guardrail challenge), shipped as real files below
 * {@code web/adm/} and served by {@link SecModule}'s {@code asset} endpoint. The pages link them with a content hash in the
 * query, so a new build never meets an old cached copy. The panel's shared files (dash-m3.*, m3-elements.js) are not touched.
 *
 * <p>The scripts are served as one bundle: the panel's soft navigation re-inserts scripts as async ones, separate files
 * could then run in any order. Every script part guards itself, so running twice on one page does no harm.
 */
public final class SecAssets {
    /** The script parts, in the order they run. */
    public static final List<String> SCRIPTS = List.of("sec-core.js", "sec-security.js", "sec-sessions.js", "sec-ip.js", "sec-audit.js",
            "sec-people.js", "sec-misc.js");
    /** The style parts, in cascade order; served as one file as well. */
    public static final List<String> STYLES = List.of("sec-base.css", "sec-security.css", "sec-sessions.css", "sec-audit.css", "sec-people.css",
            "sec-misc.css");
    public static final String BUNDLE = "sec.js";
    public static final String STYLE = "sec.css";
    public static final List<String> FILES = List.of(STYLE, BUNDLE);
    /** The stylesheet of the two pages that are not behind a sign-in (waiting room) is inlined from this file. */
    public static final String WAIT_STYLE = "sec-wait.css";

    private static final Map<String, Asset> LOADED = new LinkedHashMap<>();
    private SecAssets() {
    }

    /** One file: bytes, content type and the hash of the bytes. */
    public record Asset(String name, byte[] bytes, String contentType, String hash) {
    }

    /** The file called {@code name}, or null when it is not one of {@link #FILES}. */
    public static synchronized Asset get(String name) {
        if (name == null || !FILES.contains(name)) {
            return null;
        }
        Asset a = LOADED.get(name);
        if (a == null) {
            java.io.ByteArrayOutputStream all = new java.io.ByteArrayOutputStream();
            for (String part : BUNDLE.equals(name) ? SCRIPTS : STYLES) {
                all.writeBytes(load("web/adm/" + part));
                all.writeBytes("\n".getBytes(StandardCharsets.UTF_8));
            }
            byte[] bytes = all.toByteArray();
            CRC32 crc = new CRC32();
            crc.update(bytes);
            a = new Asset(name, bytes, name.endsWith(".css") ? "text/css; charset=utf-8" : "text/javascript; charset=utf-8", Long.toHexString(crc.getValue()));
            LOADED.put(name, a);
        }
        return a;
    }

    /** {@code <link>} and {@code <script>} tags for the page, in load order, with the hash as cache buster. */
    public static String tags() {
        StringBuilder b = new StringBuilder();
        for (String f : FILES) {
            Asset a = get(f);
            String url = "/api/" + SecModule.ID + "/asset?f=" + f + "&v=" + a.hash();
            if (f.endsWith(".css")) {
                b.append("<link rel=\"stylesheet\" href=\"").append(url).append("\">\n");
            } else {
                b.append("<script src=\"").append(url).append("\" defer></script>\n");
            }
        }
        return b.toString();
    }

    /** A stylesheet file as text, for pages that cannot reach the asset endpoint (signed-out pages); empty when missing. */
    public static String text(String file) {
        return new String(load("web/adm/" + file), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    private static byte[] load(String resource) {
        try (InputStream in = SecAssets.class.getClassLoader().getResourceAsStream(resource)) {
            return in == null ? new byte[0] : in.readAllBytes();
        } catch (IOException ex) {
            return new byte[0];
        }
    }
}
