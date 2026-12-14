package dash.gdpr;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Legal-hold flags: while a hold is set for a player (an ongoing investigation, a legal duty to keep records), the erasure of
 * that player is refused. Only the main admin sets or clears holds; the reason is mandatory and shown. Platform free.
 */
public final class LegalHolds {
    public record Hold(String key, String reason, String by, long since) {
    }

    private final Path file;
    private final Map<String, Hold> holds = new LinkedHashMap<>();

    public LegalHolds(Path file) {
        this.file = file;
        try {
            if (Files.isRegularFile(file) && Files.size(file) < 1_000_000L) {
                for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                    String[] p = line.split("\\|", -1);
                    if (p.length == 4) {
                        try {
                            holds.put(p[0], new Hold(p[0], new String(Base64.getDecoder().decode(p[1]), StandardCharsets.UTF_8),
                                    new String(Base64.getDecoder().decode(p[2]), StandardCharsets.UTF_8), Long.parseLong(p[3])));
                        } catch (IllegalArgumentException ignored) {
                            // damaged line
                        }
                    }
                }
            }
        } catch (IOException ex) {
            // start empty
        }
    }

    private static String key(Subject subject) {
        return subject.hasUuid() ? subject.uuid() : "name:" + subject.lowerName();
    }

    public synchronized Hold get(Subject subject) {
        Hold byKey = holds.get(key(subject));
        if (byKey == null && subject.hasName()) {
            byKey = holds.get("name:" + subject.lowerName());
        }
        return byKey;
    }

    public synchronized List<Hold> all() {
        return new ArrayList<>(holds.values());
    }

    public synchronized boolean set(Subject subject, String reason, String by, long now) {
        if (reason == null || reason.isBlank() || holds.size() >= 500) {
            return false;
        }
        String clean = reason.strip().replaceAll("\\p{Cntrl}", " ");
        holds.put(key(subject), new Hold(key(subject), clean.length() > 300 ? clean.substring(0, 300) : clean, by == null ? "" : by, now));
        save();
        return true;
    }

    public synchronized boolean clear(Subject subject) {
        boolean removed = holds.remove(key(subject)) != null;
        if (subject.hasName()) {
            removed |= holds.remove("name:" + subject.lowerName()) != null;
        }
        if (removed) {
            save();
        }
        return removed;
    }

    private void save() {
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            Files.createDirectories(file.getParent());
            List<String> lines = new ArrayList<>();
            for (Hold h : holds.values()) {
                lines.add(String.join("|", h.key(), Base64.getEncoder().encodeToString(h.reason().getBytes(StandardCharsets.UTF_8)),
                        Base64.getEncoder().encodeToString(h.by().getBytes(StandardCharsets.UTF_8)), String.valueOf(h.since())));
            }
            Files.write(temp, lines, StandardCharsets.UTF_8);
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ex) {
            // the in-memory state stays; the page shows holds from memory
        }
    }
}
