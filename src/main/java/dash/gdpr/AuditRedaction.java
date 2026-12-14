package dash.gdpr;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The anonymised view of the audit log. The audit log is a hash chain (see {@code dash/audit}): its rows are never edited or
 * deleted by erasure, because that would break the chain. Instead, an erased identifier (name, uuid) is recorded here as a
 * one-way hash with its pseudonym token, and every place that shows audit rows passes the text through {@link #apply}: words
 * whose hash is known are replaced by the token. The identifier itself is not stored. The signed chain export still holds the
 * original rows (that is what makes it verifiable); the audit retention setting removes them with time. Platform free.
 */
public final class AuditRedaction {
    private static final Pattern WORD = Pattern.compile("[A-Za-z0-9_-]+(?:\\.[A-Za-z0-9_-]+)*");

    private final Path file;
    private final Pseudonyms pseudonyms;
    private final Map<String, String> tokens = new ConcurrentHashMap<>();

    public AuditRedaction(Path file, Pseudonyms pseudonyms) {
        this.file = file;
        this.pseudonyms = pseudonyms;
        load();
    }

    private void load() {
        try {
            if (Files.isRegularFile(file) && Files.size(file) < 5_000_000L) {
                for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                    String[] p = line.split("\\|", -1);
                    if (p.length >= 2 && p[0].matches("[0-9a-f]{64}") && p[1].matches("p-[0-9a-f]{8}")) {
                        tokens.put(p[0], p[1]);
                    }
                }
            }
        } catch (IOException ex) {
            // an unreadable file only means an empty view
        }
    }

    /** Remembers that this identifier is erased. Returns false when it was known already. */
    public synchronized boolean add(String identifier, String token, long time) {
        if (identifier == null || identifier.isBlank()) {
            return false;
        }
        String hash = pseudonyms.hash(identifier);
        if (tokens.putIfAbsent(hash, token) != null) {
            return false;
        }
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, hash + "|" + token + "|" + time + "\n", StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ex) {
            // still effective in memory; the page tells the administrator when the file cannot be written
        }
        return true;
    }

    public boolean isRedacted(String identifier) {
        return identifier != null && !tokens.isEmpty() && tokens.containsKey(pseudonyms.hash(identifier));
    }

    public boolean any() {
        return !tokens.isEmpty();
    }

    public int size() {
        return tokens.size();
    }

    /** The text with every erased identifier replaced by its token. */
    public String apply(String text) {
        if (text == null || text.isEmpty() || tokens.isEmpty()) {
            return text;
        }
        Matcher m = WORD.matcher(text);
        StringBuilder out = null;
        int last = 0;
        while (m.find()) {
            String token = tokens.get(pseudonyms.hash(m.group()));
            if (token != null) {
                if (out == null) {
                    out = new StringBuilder(text.length());
                }
                out.append(text, last, m.start()).append(token);
                last = m.end();
            }
        }
        if (out == null) {
            return text;
        }
        return out.append(text, last, text.length()).toString();
    }

    public List<String> apply(List<String> texts) {
        return texts.stream().map(this::apply).toList();
    }

    /** The redaction the audit page uses (installed by the module). */
    public static final class Holder {
        private static volatile AuditRedaction current;

        private Holder() {
        }

        public static void install(AuditRedaction redaction) {
            current = redaction;
        }

        public static void uninstall(AuditRedaction redaction) {
            if (current == redaction) {
                current = null;
            }
        }

        public static AuditRedaction current() {
            return current;
        }

        /** The text as the audit pages should show it. */
        public static String show(String text) {
            AuditRedaction r = current;
            return r == null ? text : r.apply(text);
        }

        /** True when a search for this text would only find rows of an erased person. */
        public static boolean isErasedTerm(String query) {
            AuditRedaction r = current;
            return r != null && r.any() && r.isRedacted(query);
        }
    }
}
