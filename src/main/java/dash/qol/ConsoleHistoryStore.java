package dash.qol;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Console command history and favourites per panel user (and per server in NeoDash). One small file per user and scope
 * below the module folder, named by a hash so user names never become paths. Lines are {@code H <command>} (oldest first)
 * and {@code F <command>}; stored commands never contain control characters, so a line is always one command.
 * Commands that carry passwords ({@link QolRules#isSecretCommand}) are never written. Thread safe.
 */
public final class ConsoleHistoryStore {
    public static final int MAX_HISTORY = 100;
    public static final int MAX_FAVOURITES = 30;

    private final Path dir;
    private final Map<String, Entry> cache = new HashMap<>();

    public ConsoleHistoryStore(Path dir) {
        this.dir = dir;
    }

    /** Snapshot of one user's lists. */
    public record Lists(List<String> history, List<String> favourites) {
    }

    private static final class Entry {
        final List<String> history = new ArrayList<>();
        final List<String> favourites = new ArrayList<>();
    }

    public synchronized Lists get(String user, String scope) {
        Entry e = load(user, scope);
        return new Lists(List.copyOf(e.history), List.copyOf(e.favourites));
    }

    /** Adds a sent command at the end (moving an older copy); false when the command may not be stored. */
    public synchronized boolean record(String user, String scope, String command) {
        String text = QolRules.storableCommand(command);
        if (text == null) {
            return false;
        }
        Entry e = load(user, scope);
        e.history.remove(text);
        e.history.add(text);
        while (e.history.size() > MAX_HISTORY) {
            e.history.remove(0);
        }
        save(user, scope, e);
        return true;
    }

    /** Stars or unstars a command; false when the command may not be stored or the list is full. */
    public synchronized boolean favourite(String user, String scope, String command, boolean on) {
        String text = QolRules.storableCommand(command);
        if (text == null) {
            return false;
        }
        Entry e = load(user, scope);
        if (on) {
            if (!e.favourites.contains(text)) {
                if (e.favourites.size() >= MAX_FAVOURITES) {
                    return false;
                }
                e.favourites.add(text);
            }
        } else {
            e.favourites.remove(text);
        }
        save(user, scope, e);
        return true;
    }

    /** Forgets the history (favourites stay). */
    public synchronized void clearHistory(String user, String scope) {
        Entry e = load(user, scope);
        e.history.clear();
        save(user, scope, e);
    }

    /** {@code from} was merged into {@code to}: favourites fill up the list of {@code to}, the history of {@code from} is dropped. */
    public synchronized void adopt(String from, String to, String scope) throws IOException {
        Path old = fileOf(from, scope);
        for (String command : get(from, scope).favourites()) {
            favourite(to, scope, command, true);
        }
        cache.remove(key(from, scope));
        Files.deleteIfExists(old);
    }

    private static String key(String user, String scope) {
        return (user == null ? "" : user.toLowerCase(Locale.ROOT)) + "\n" + (scope == null ? "" : scope);
    }

    Path fileOf(String user, String scope) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(key(user, scope).getBytes(StandardCharsets.UTF_8));
            return dir.resolve(HexFormat.of().formatHex(hash, 0, 16) + ".hist");
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private Entry load(String user, String scope) {
        String key = key(user, scope);
        Entry cached = cache.get(key);
        if (cached != null) {
            return cached;
        }
        Entry e = new Entry();
        Path file = fileOf(user, scope);
        if (Files.isRegularFile(file)) {
            try {
                for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                    if (line.length() < 3 || line.charAt(1) != ' ') {
                        continue;
                    }
                    String text = QolRules.storableCommand(line.substring(2));
                    if (text == null) {
                        continue;
                    }
                    if (line.charAt(0) == 'H' && !e.history.contains(text)) {
                        e.history.add(text);
                    } else if (line.charAt(0) == 'F' && !e.favourites.contains(text) && e.favourites.size() < MAX_FAVOURITES) {
                        e.favourites.add(text);
                    }
                }
                while (e.history.size() > MAX_HISTORY) {
                    e.history.remove(0);
                }
            } catch (IOException ignored) {
                // unreadable file: start empty, the next save replaces it
            }
        }
        if (cache.size() > 500) {
            cache.clear();
        }
        cache.put(key, e);
        return e;
    }

    private void save(String user, String scope, Entry e) {
        StringBuilder out = new StringBuilder();
        for (String h : e.history) {
            out.append("H ").append(h).append('\n');
        }
        for (String f : e.favourites) {
            out.append("F ").append(f).append('\n');
        }
        Path file = fileOf(user, scope);
        try {
            Files.createDirectories(dir);
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, out.toString(), StandardCharsets.UTF_8);
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ignored) {
            // history is a convenience: a failed write keeps the in-memory lists
        }
    }
}
