package dash.security;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Iterator;

/** Validates an uploaded server icon before it replaces {@code server-icon.png}. */
public final class ServerIcon {
    private static final int SIZE = 64;
    private static final int MAX_BYTES = 1024 * 1024;
    private static final byte[] PNG_SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};

    private ServerIcon() {
    }

    /**
     * Returns null when the bytes are a 64x64 PNG (what Minecraft requires for a server icon), otherwise a short
     * reason. The dimensions are read from the header before any pixel data is decoded, so an oversized image
     * cannot be used to exhaust memory.
     */
    public static String validate(byte[] data) {
        if (data == null || data.length < PNG_SIGNATURE.length + 25) {
            return "The server icon must be a PNG image.";
        }
        if (data.length > MAX_BYTES) {
            return "The server icon is too large (maximum 1 MiB).";
        }
        for (int i = 0; i < PNG_SIGNATURE.length; i++) {
            if (data[i] != PNG_SIGNATURE[i]) {
                return "The server icon must be a PNG image.";
            }
        }
        try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(data))) {
            Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName("png");
            if (input == null || !readers.hasNext()) {
                return "The server icon could not be read.";
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                if (reader.getWidth(0) != SIZE || reader.getHeight(0) != SIZE) {
                    return "The server icon must be exactly " + SIZE + "x" + SIZE + " pixels.";
                }
                reader.read(0);
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            return "The server icon could not be read.";
        }
        return null;
    }
}
