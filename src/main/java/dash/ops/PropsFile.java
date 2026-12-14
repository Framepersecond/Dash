package dash.ops;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Properties;

/**
 * Small state files of the operations modules (restart schedule, maintenance state): UTF-8 {@link Properties}, written
 * through a temporary file and an atomic move so a crash never leaves a half-written file. Platform free.
 */
public final class PropsFile {
    private PropsFile() {
    }

    /** The stored properties, or an empty set when the file is missing or unreadable. */
    public static Properties load(Path file) {
        Properties props = new Properties();
        if (file == null || !Files.isRegularFile(file)) {
            return props;
        }
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            props.load(reader);
        } catch (IOException | IllegalArgumentException ex) {
            return new Properties();
        }
        return props;
    }

    /** Writes the properties atomically; false when the folder is not writable. */
    public static boolean save(Path file, Properties props) {
        try {
            Files.createDirectories(file.getParent());
            Path temp = file.resolveSibling(file.getFileName() + ".tmp");
            try (Writer writer = Files.newBufferedWriter(temp, StandardCharsets.UTF_8)) {
                props.store(writer, null);
            }
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (IOException ex) {
            return false;
        }
    }

    /** Text without control characters and legacy colour paragraphs, trimmed and cut to {@code max} characters. */
    public static String clean(String value, int max) {
        if (value == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(Math.min(value.length(), max));
        for (int i = 0; i < value.length() && out.length() < max; i++) {
            char c = value.charAt(i);
            out.append(Character.isISOControl(c) || c == '§' ? ' ' : c);
        }
        return out.toString().trim();
    }
}
