package dash.chatmod;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;

/**
 * The word-filter rules of the module, one line per rule in {@code rules.txt} below the module's folder (atomic writes, a damaged
 * line is skipped). Platform free.
 */
public final class RuleStore {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String ALPHABET = "abcdefghijklmnopqrstuvwxyz0123456789";

    private final Path file;
    private final List<Rule> rules = new ArrayList<>();

    public RuleStore(Path dir) {
        this.file = dir.resolve("rules.txt");
        load();
    }

    private synchronized void load() {
        rules.clear();
        try {
            if (Files.isRegularFile(file) && !Files.isSymbolicLink(file) && Files.size(file) < 2_000_000L) {
                for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                    Rule rule = Rule.fromLine(line);
                    if (rule != null && rules.size() < RuleSet.MAX_RULES) {
                        rules.add(rule);
                    }
                }
            }
        } catch (IOException ex) {
            // start without rules rather than failing
        }
    }

    public synchronized List<Rule> list() {
        return List.copyOf(rules);
    }

    public synchronized int size() {
        return rules.size();
    }

    /** Adds a rule; returns it, or null when the list is full. The caller validated it with {@link Rule#problem}. */
    public synchronized Rule add(Rule.Kind kind, String pattern, Rule.Action action, int muteMinutes, boolean notify) {
        if (rules.size() >= RuleSet.MAX_RULES) {
            return null;
        }
        String id;
        do {
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < 8; i++) {
                b.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
            }
            id = b.toString();
        } while (find(id) != null);
        Rule rule = new Rule(id, kind, pattern, action, muteMinutes, notify, true);
        rules.add(rule);
        save();
        return rule;
    }

    public synchronized Rule find(String id) {
        for (Rule rule : rules) {
            if (rule.id().equals(id)) {
                return rule;
            }
        }
        return null;
    }

    public synchronized boolean remove(String id) {
        boolean removed = rules.removeIf(rule -> rule.id().equals(id));
        if (removed) {
            save();
        }
        return removed;
    }

    public synchronized boolean setEnabled(String id, boolean enabled) {
        for (int i = 0; i < rules.size(); i++) {
            if (rules.get(i).id().equals(id)) {
                rules.set(i, rules.get(i).withEnabled(enabled));
                save();
                return true;
            }
        }
        return false;
    }

    private void save() {
        Path temp = file.resolveSibling("rules.txt.tmp");
        try {
            Files.createDirectories(file.getParent());
            List<String> lines = new ArrayList<>();
            for (Rule rule : rules) {
                lines.add(rule.toLine());
            }
            Files.write(temp, lines, StandardCharsets.UTF_8);
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ex) {
            try {
                Files.deleteIfExists(temp);
            } catch (IOException ignored) {
                // nothing more to do
            }
        }
    }
}
