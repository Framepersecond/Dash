package dash.web;

import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.CRC32;

/**
 * The page styles and scripts of the public pages (report, support, ... see {@link PublicKit}), served straight out of the jar
 * from {@code web/pub/}. Like the shared design files they carry a content hash in the file name
 * ({@code /assets/pub/kit-1a2b3c4d.css}), so browsers cache them for good and an update never leaves an old copy behind.
 *
 * <p>Adding a page's files: put {@code web/pub/<name>.css} and/or {@code <name>.js} into the jar resources, add the name to
 * {@link #NAMES}, and load them with {@code PublicKit.page(...)} (which also loads the kit's own {@code kit.css} / {@code kit.js}).
 * The panel server and the public website serve everything under {@link #ASSET_PREFIX} through {@link #isAsset} / {@link #bytes}.
 */
public final class BundledPublic {
    public static final String ASSET_PREFIX = "/assets/pub/";

    /** Every bundled page asset name (without extension). */
    private static final String[] NAMES = {"kit", "report", "support", "apply", "appeal", "status", "site"};

    private record Asset(byte[] body, String type) {
    }

    /** Request path to file, built once. */
    private static final Map<String, Asset> BY_PATH = new LinkedHashMap<>();
    /** File name ("kit.css") to its hashed request path. */
    private static final Map<String, String> PATHS = new LinkedHashMap<>();

    static {
        for (String name : NAMES) {
            for (String ext : new String[] {"css", "js"}) {
                byte[] body = load("web/pub/" + name + "." + ext);
                if (body.length == 0) {
                    continue;
                }
                String path = ASSET_PREFIX + name + "-" + hash(body) + "." + ext;
                BY_PATH.put(path, new Asset(body, "css".equals(ext) ? "text/css; charset=utf-8" : "text/javascript; charset=utf-8"));
                PATHS.put(name + "." + ext, path);
            }
        }
    }

    private BundledPublic() {
    }

    /** True for the exact hashed path of a bundled page asset. */
    public static boolean isAsset(String path) {
        return path != null && BY_PATH.containsKey(path);
    }

    /** The file behind a request path, or an empty array. */
    public static byte[] bytes(String path) {
        Asset asset = path == null ? null : BY_PATH.get(path);
        return asset == null ? new byte[0] : asset.body();
    }

    public static String contentType(String path) {
        Asset asset = path == null ? null : BY_PATH.get(path);
        return asset == null ? "text/plain; charset=utf-8" : asset.type();
    }

    /** The hashed request path of {@code file} (for example {@code "kit.css"}), or "" when there is no such file. */
    public static String path(String file) {
        return PATHS.getOrDefault(file, "");
    }

    /**
     * Markup for {@code <head>}: for every name the stylesheet (render-blocking, so the page never flashes unstyled) and then the
     * script (deferred). Names without a file are skipped.
     */
    public static String headTags(String... names) {
        StringBuilder out = new StringBuilder();
        for (String name : names) {
            String css = path(name + ".css");
            if (!css.isEmpty()) {
                out.append("<link rel=\"stylesheet\" href=\"").append(css).append("\">\n");
            }
        }
        for (String name : names) {
            String js = path(name + ".js");
            if (!js.isEmpty()) {
                out.append("<script src=\"").append(js).append("\" defer></script>\n");
            }
        }
        return out.toString();
    }

    private static String hash(byte[] body) {
        CRC32 crc = new CRC32();
        crc.update(body);
        return Long.toHexString(crc.getValue());
    }

    private static byte[] load(String resource) {
        try (InputStream input = BundledPublic.class.getClassLoader().getResourceAsStream(resource)) {
            return input == null ? new byte[0] : input.readAllBytes();
        } catch (IOException ignored) {
            return new byte[0];
        }
    }
}
