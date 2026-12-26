package dash.adm;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** The English texts of the security pages for the translation run: {@code web/adm/sec-texts.txt}, one per line, {0} {1} mark dynamic parts. */
public final class SecTexts {
    public static final String RESOURCE = "web/adm/sec-texts.txt";
    private static volatile List<String> loaded;

    private SecTexts() {
    }

    public static List<String> all() {
        List<String> texts = loaded;
        if (texts == null) {
            try (InputStream in = SecTexts.class.getClassLoader().getResourceAsStream(RESOURCE)) {
                String raw = in == null ? "" : new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
                texts = raw.lines().map(String::strip).filter(l -> !l.isEmpty() && !l.startsWith("#")).distinct().toList();
            } catch (IOException ex) {
                texts = List.of();
            }
            loaded = texts;
        }
        return texts;
    }
}
