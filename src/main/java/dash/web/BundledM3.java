package dash.web;

import java.io.IOException;
import java.io.InputStream;

/**
 * Serves the Material 3 Expressive design layer (tokens + shell styles, the element library and the
 * shell runtime) straight out of the jar so the panel renders correctly on LAN-only servers.
 *
 * <p>File names carry a content hash, so responses are cached indefinitely and change with every update.
 */
public final class BundledM3 {

    private static final byte[] STYLE = load("web/dash-m3.css");
    private static final byte[] ELEMENTS = load("web/m3-elements.js");
    private static final byte[] RUNTIME = load("web/dash-m3.js");

    // The content hash is part of every path, so an update never leaves browsers on a cached old copy.
    public static final String STYLE_PATH = "/assets/dash-m3-" + hash(STYLE) + ".css";
    public static final String ELEMENTS_PATH = "/assets/m3-elements-" + hash(ELEMENTS) + ".js";
    public static final String RUNTIME_PATH = "/assets/dash-m3-" + hash(RUNTIME) + ".js";

    private BundledM3() {
    }

    public static byte[] style() {
        return STYLE;
    }

    public static byte[] elements() {
        return ELEMENTS;
    }

    public static byte[] runtime() {
        return RUNTIME;
    }

    /** Markup for {@code <head>}: fonts, the design stylesheet and both scripts (render-blocking on purpose). */
    public static String headTags() {
        return "<link rel=\"preconnect\" href=\"https://fonts.googleapis.com\">\n"
                + "<link rel=\"preconnect\" href=\"https://fonts.gstatic.com\" crossorigin>\n"
                + "<link href=\"https://fonts.googleapis.com/css2?family=Roboto+Flex:opsz,wdth,wght@8..144,25..151,100..1000&family=JetBrains+Mono:wght@400;500;600&display=swap\" rel=\"stylesheet\">\n"
                + "<link href=\"https://fonts.googleapis.com/css2?family=Material+Symbols+Rounded:opsz,wght,FILL,GRAD@20..48,100..700,0..1,-50..200&display=block\" rel=\"stylesheet\">\n"
                + "<link rel=\"stylesheet\" href=\"" + STYLE_PATH + "\">\n"
                + "<script src=\"" + ELEMENTS_PATH + "\"></script>\n"
                + "<script src=\"" + RUNTIME_PATH + "\"></script>\n";
    }

    private static String hash(byte[] body) {
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        crc.update(body);
        return Long.toHexString(crc.getValue());
    }

    private static byte[] load(String resource) {
        try (InputStream input = BundledM3.class.getClassLoader().getResourceAsStream(resource)) {
            return input == null ? new byte[0] : input.readAllBytes();
        } catch (IOException ignored) {
            return new byte[0];
        }
    }
}
