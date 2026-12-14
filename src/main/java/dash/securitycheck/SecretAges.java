package dash.securitycheck;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * Remembers since when a secret has its current value, by its public fingerprint (never the secret): a new fingerprint
 * for a key (a rotation, a manual edit) starts the clock again. The first time a secret is seen the clock starts then,
 * so the age is "at least since". One line per key: {@code key <tab> fingerprint <tab> firstSeenMillis}. Platform free.
 */
public final class SecretAges {
    public static final int MAX_KEYS = 500;

    private final Path file;
    private final LongSupplier clock;
    private final Map<String, String[]> entries = new LinkedHashMap<>();

    public SecretAges(Path file, LongSupplier clock) {
        this.file = file;
        this.clock = clock == null ? System::currentTimeMillis : clock;
        load();
    }

    /**
     * Epoch millis since when {@code key} has the secret with {@code fingerprint}; records the fingerprint when it is new
     * or changed. An empty fingerprint (no secret) forgets the key and returns 0.
     */
    public synchronized long since(String key, String fingerprint) {
        String k = clean(key);
        String fp = clean(fingerprint);
        if (k.isEmpty()) {
            return 0L;
        }
        String[] known = entries.get(k);
        if (fp.isEmpty()) {
            if (known != null) {
                entries.remove(k);
                save();
            }
            return 0L;
        }
        if (known != null && known[0].equals(fp)) {
            return Long.parseLong(known[1]);
        }
        long now = clock.getAsLong();
        entries.put(k, new String[] {fp, Long.toString(now)});
        while (entries.size() > MAX_KEYS) {
            entries.remove(entries.keySet().iterator().next());
        }
        save();
        return now;
    }

    /** Whole days between {@code since} and now (0 when unknown). */
    public long ageDays(long since) {
        return since <= 0 ? 0L : Math.max(0L, (clock.getAsLong() - since) / 86_400_000L);
    }

    private static String clean(String value) {
        return value == null ? "" : value.replaceAll("[^A-Za-z0-9._:-]", "");
    }

    private void load() {
        if (file == null || !Files.isRegularFile(file)) {
            return;
        }
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String[] p = line.split("\t", -1);
                if (p.length == 3 && !clean(p[0]).isEmpty() && !clean(p[1]).isEmpty()) {
                    try {
                        entries.put(clean(p[0]), new String[] {clean(p[1]), Long.toString(Long.parseLong(p[2].trim()))});
                    } catch (NumberFormatException ignored) {
                        // a damaged line is dropped
                    }
                }
            }
        } catch (IOException ignored) {
            // start empty
        }
    }

    private void save() {
        if (file == null) {
            return;
        }
        StringBuilder out = new StringBuilder();
        entries.forEach((k, v) -> out.append(k).append('\t').append(v[0]).append('\t').append(v[1]).append('\n'));
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, out, StandardCharsets.UTF_8);
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ignored) {
            // the next call tries again
        }
    }
}
