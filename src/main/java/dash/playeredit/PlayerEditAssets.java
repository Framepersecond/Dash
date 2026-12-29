package dash.playeredit;

import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.CRC32;

/**
 * The inventory page's own scripts and stylesheet, shipped as real files in the jar ({@code web/inventory/*}) and served by
 * the module's {@code asset} endpoint. The page links them with a content hash in the query, so a new build never meets an
 * old cached copy. Shared panel files (dash-m3.*, m3-elements.js) are not touched.
 */
public final class PlayerEditAssets {
    /** The script sources, in the order they run. They are served as one file ({@link #BUNDLE}), because the panel's soft navigation
     *  re-inserts scripts as async ones: separate files could then run in any order. */
    public static final java.util.List<String> SCRIPTS = java.util.List.of("pe-core.js", "pe-picker.js", "pe-slots.js", "pe-vitals.js", "pe-skin.js");
    public static final String BUNDLE = "pe.js";
    public static final String STYLE = "pe.css";
    /** The first script alone: other pages use it for the item pictures. */
    public static final String CORE = "pe-core.js";
    /** The files the {@code asset} endpoint serves. */
    public static final java.util.List<String> FILES = java.util.List.of(STYLE, BUNDLE);

    private static final Map<String, Asset> LOADED = new LinkedHashMap<>();

    private PlayerEditAssets() {
    }

    /** One file: bytes, content type and the hash of the bytes. */
    public record Asset(String name, byte[] bytes, String contentType, String hash) {
    }

    /** The file called {@code name}, or null when it is not one of {@link #FILES}. */
    public static synchronized Asset get(String name) {
        if (name == null || !FILES.contains(name) && !CORE.equals(name)) {
            return null;
        }
        Asset a = LOADED.get(name);
        if (a == null) {
            byte[] bytes;
            if (BUNDLE.equals(name)) {
                java.io.ByteArrayOutputStream all = new java.io.ByteArrayOutputStream();
                for (String part : SCRIPTS) {
                    all.writeBytes(load("web/inventory/" + part));
                    all.writeBytes("\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
                }
                bytes = all.toByteArray();
            } else {
                bytes = load("web/inventory/" + name);
            }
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
            String url = "/api/player-edit/asset?f=" + f + "&v=" + a.hash();
            if (f.endsWith(".css")) {
                b.append("<link rel=\"stylesheet\" href=\"").append(url).append("\">\n");
            } else {
                b.append("<script src=\"").append(url).append("\" defer></script>\n");
            }
        }
        return b.toString();
    }

    private static byte[] load(String resource) {
        try (InputStream in = PlayerEditAssets.class.getClassLoader().getResourceAsStream(resource)) {
            return in == null ? new byte[0] : in.readAllBytes();
        } catch (IOException ex) {
            return new byte[0];
        }
    }
}
