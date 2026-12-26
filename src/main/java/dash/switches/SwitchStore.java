package dash.switches;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

/**
 * Custom switches, stored in one tab separated file in the module folder (one switch per line, tabs, line breaks and
 * backslashes escaped). Thread safe; every change is written at once (temp file + move).
 */
public final class SwitchStore {
    public static final int MAX_SWITCHES = 50;

    /** One switch. {@code onCommands}/{@code offCommands} run as the console; {@code editor} saved them last. */
    public record Switch(int id, String label, String description, List<String> onCommands, List<String> offCommands,
                         String permission, boolean on, String editor, long updatedAt, String toggledBy, long toggledAt) {
        public Switch {
            label = label == null ? "" : label;
            description = description == null ? "" : description;
            onCommands = onCommands == null ? List.of() : List.copyOf(onCommands);
            offCommands = offCommands == null ? List.of() : List.copyOf(offCommands);
            permission = permission == null ? "" : permission;
            editor = editor == null ? "" : editor;
            toggledBy = toggledBy == null ? "" : toggledBy;
        }
    }

    private final Path file;
    private final List<Switch> switches = new ArrayList<>();
    private int nextId = 1;

    public SwitchStore(Path file) {
        this.file = file;
        load();
    }

    public synchronized List<Switch> list() {
        return Collections.unmodifiableList(new ArrayList<>(switches));
    }

    public synchronized Optional<Switch> find(int id) {
        return switches.stream().filter(s -> s.id() == id).findFirst();
    }

    /**
     * Creates ({@code id <= 0}) or replaces a switch; keeps state and toggle history of an existing one. Values must be
     * validated by the caller. Returns the stored switch, or empty when the id is unknown or the limit is reached.
     */
    public synchronized Optional<Switch> save(int id, String label, String description, List<String> on, List<String> off,
                                              String permission, String editor, long now) {
        if (id <= 0) {
            if (switches.size() >= MAX_SWITCHES) {
                return Optional.empty();
            }
            Switch created = new Switch(nextId++, label, description, on, off, permission, false, editor, now, "", 0);
            switches.add(created);
            write();
            return Optional.of(created);
        }
        for (int i = 0; i < switches.size(); i++) {
            Switch old = switches.get(i);
            if (old.id() == id) {
                Switch updated = new Switch(id, label, description, on, off, permission, old.on(), editor, now,
                        old.toggledBy(), old.toggledAt());
                switches.set(i, updated);
                write();
                return Optional.of(updated);
            }
        }
        return Optional.empty();
    }

    public synchronized boolean delete(int id) {
        boolean removed = switches.removeIf(s -> s.id() == id);
        if (removed) {
            write();
        }
        return removed;
    }

    public synchronized Optional<Switch> setState(int id, boolean on, String by, long now) {
        for (int i = 0; i < switches.size(); i++) {
            Switch old = switches.get(i);
            if (old.id() == id) {
                Switch updated = new Switch(id, old.label(), old.description(), old.onCommands(), old.offCommands(),
                        old.permission(), on, old.editor(), old.updatedAt(), by, now);
                switches.set(i, updated);
                write();
                return Optional.of(updated);
            }
        }
        return Optional.empty();
    }

    // ------------------------------------------------------------------ file

    private void load() {
        if (file == null || !Files.isRegularFile(file)) {
            return;
        }
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                if (line.isBlank() || line.startsWith("#")) {
                    continue;
                }
                String[] f = line.split("\t", -1);
                if (f.length < 11) {
                    continue;
                }
                try {
                    int id = Integer.parseInt(f[0]);
                    Switch s = new Switch(id, unescape(f[1]), unescape(f[2]), lines(unescape(f[3])), lines(unescape(f[4])),
                            unescape(f[5]), "1".equals(f[6]), unescape(f[7]), Long.parseLong(f[8]), unescape(f[9]),
                            Long.parseLong(f[10]));
                    switches.add(s);
                    nextId = Math.max(nextId, id + 1);
                } catch (NumberFormatException ignored) {
                    // broken line: skipped
                }
            }
        } catch (IOException ignored) {
            // unreadable file: start empty, the next save writes a new one
        }
    }

    private void write() {
        if (file == null) {
            return;
        }
        StringBuilder out = new StringBuilder("# Dash custom switches: id, label, description, on, off, permission, state, editor, updated, toggled by, toggled at\n");
        for (Switch s : switches) {
            out.append(s.id()).append('\t').append(escape(s.label())).append('\t').append(escape(s.description())).append('\t')
                    .append(escape(String.join("\n", s.onCommands()))).append('\t').append(escape(String.join("\n", s.offCommands())))
                    .append('\t').append(escape(s.permission())).append('\t').append(s.on() ? "1" : "0").append('\t')
                    .append(escape(s.editor())).append('\t').append(s.updatedAt()).append('\t').append(escape(s.toggledBy()))
                    .append('\t').append(s.toggledAt()).append('\n');
        }
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, out.toString(), StandardCharsets.UTF_8);
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ex) {
            throw new IllegalStateException("Could not save the custom switches.", ex);
        }
    }

    private static List<String> lines(String text) {
        List<String> out = new ArrayList<>();
        for (String line : text.split("\n")) {
            if (!line.isBlank()) {
                out.add(line);
            }
        }
        return out;
    }

    static String escape(String text) {
        StringBuilder out = new StringBuilder(text.length() + 8);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '\\' -> out.append("\\\\");
                case '\t' -> out.append("\\t");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                default -> out.append(c);
            }
        }
        return out.toString();
    }

    static String unescape(String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\\' && i + 1 < text.length()) {
                char n = text.charAt(++i);
                switch (n) {
                    case 't' -> out.append('\t');
                    case 'n' -> out.append('\n');
                    case 'r' -> out.append('\r');
                    default -> out.append(n);
                }
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }
}
