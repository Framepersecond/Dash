package dash.playeredit;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Hooks of the inventory page into the player editing module. The page itself is {@code dash.web.InventoryPage}; its scripts
 * and stylesheet are real files in {@code web/inventory/} ({@link PlayerEditAssets}). What remains here: whether the module is
 * installed, and the English source texts of the page for the translation run.
 */
public final class PlayerEditUi {
    private PlayerEditUi() {
    }

    /** Whether the module's server side is installed (the page needs it for the slots and the picker). */
    public static boolean available() {
        return PlayerEditPlatform.Holder.current() != null;
    }

    /**
     * Every English text the page's scripts and server messages show, one per line in {@code web/inventory/pe-texts.txt}
     * ({@code {0}} marks a value). The panel's translator looks them up by exactly this text, so the file is the source for
     * the dictionaries ({@code web/i18n/*.json}).
     */
    public static final List<String> TEXTS = loadTexts();

    private static List<String> loadTexts() {
        List<String> out = new ArrayList<>();
        try (InputStream in = PlayerEditUi.class.getClassLoader().getResourceAsStream("web/inventory/pe-texts.txt")) {
            if (in != null) {
                for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
                    String t = line.strip();
                    if (!t.isEmpty() && !t.startsWith("#")) {
                        out.add(t);
                    }
                }
            }
        } catch (IOException ignored) {
            // no texts: the page then shows English
        }
        return List.copyOf(out);
    }
}
