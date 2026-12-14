package dash.community;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * Incidents of the public status page. Lifecycle: {@code INVESTIGATING -> IDENTIFIED -> MONITORING -> RESOLVED}; staff can
 * move an incident to any open step, resolve it, and re-open a resolved one. Automatic incidents carry a {@code key}
 * (for example {@code restart}); at most one open automatic incident exists per key, and it resolves itself when the
 * condition ends. Title and text are written by staff (or by the fixed automatic wording) and shown to the public, so
 * they are length limited here and escaped wherever they are rendered. At most 200 incidents are kept (the oldest
 * resolved ones go first). Thread-safe. Platform free.
 */
public final class Incidents {
    public enum Status {
        INVESTIGATING, IDENTIFIED, MONITORING, RESOLVED;

        public boolean open() {
            return this != RESOLVED;
        }

        public static Status parse(String value) {
            try {
                return valueOf(value == null ? "" : value.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                return null;
            }
        }
    }

    public enum Impact {
        NONE, MINOR, MAJOR, MAINTENANCE;

        public static Impact parse(String value) {
            try {
                return valueOf(value == null ? "" : value.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                return null;
            }
        }
    }

    public static final int MAX_TITLE = 100;
    public static final int MAX_TEXT = 1000;
    public static final int MAX_KEPT = 200;

    public record Incident(String id, String key, boolean auto, String title, String text, Status status, Impact impact,
            long createdAt, long updatedAt, long resolvedAt, String by) {
    }

    public record Result(boolean ok, String message, String id) {
    }

    private final Path file;
    private final List<Incident> items = new ArrayList<>();

    public Incidents(Path file) {
        this.file = file;
        if (file != null) {
            for (String line : Lines.read(file)) {
                String[] p = Lines.split(line);
                if (p == null || p.length < 11) {
                    continue;
                }
                Status status = Status.parse(p[5]);
                Impact impact = Impact.parse(p[6]);
                if (status == null || impact == null) {
                    continue;
                }
                items.add(new Incident(p[0], p[1], "1".equals(p[2]), p[3], p[4], status, impact,
                        Lines.num(p[7], 0), Lines.num(p[8], 0), Lines.num(p[9], 0), p[10]));
                if (items.size() >= MAX_KEPT) {
                    break;
                }
            }
        }
    }

    private void save() {
        if (file == null) {
            return;
        }
        List<String> lines = new ArrayList<>();
        for (Incident i : items) {
            lines.add(Lines.join(i.id(), i.key(), i.auto() ? "1" : "0", i.title(), i.text(), i.status().name(), i.impact().name(),
                    Long.toString(i.createdAt()), Long.toString(i.updatedAt()), Long.toString(i.resolvedAt()), i.by()));
        }
        Lines.write(file, lines);
    }

    /** Manual incident created by staff. */
    public synchronized Result create(String title, String text, String impact, String by, long now) {
        String t = NameRules.line(title, MAX_TITLE);
        String body = NameRules.text(text, MAX_TEXT);
        Impact imp = impact == null || impact.isBlank() ? Impact.MINOR : Impact.parse(impact);
        if (t.isEmpty()) {
            return new Result(false, "A title is required.", "");
        }
        if (imp == null) {
            return new Result(false, "Unknown impact.", "");
        }
        Incident created = new Incident(UUID.randomUUID().toString().substring(0, 8), "", false, t, body, Status.INVESTIGATING, imp, now, now, 0, by == null ? "" : by);
        items.add(0, created);
        trim();
        save();
        return new Result(true, "Incident created.", created.id());
    }

    /** Edits title, text, status and impact of an incident (also re-opens a resolved one when the new status is open). */
    public synchronized Result update(String id, String title, String text, String status, String impact, long now) {
        int index = indexOf(id);
        if (index < 0) {
            return new Result(false, "Incident not found.", id);
        }
        Incident old = items.get(index);
        String t = NameRules.line(title, MAX_TITLE);
        Status st = status == null || status.isBlank() ? old.status() : Status.parse(status);
        Impact imp = impact == null || impact.isBlank() ? old.impact() : Impact.parse(impact);
        if (t.isEmpty()) {
            return new Result(false, "A title is required.", id);
        }
        if (st == null || imp == null) {
            return new Result(false, "Unknown status or impact.", id);
        }
        long resolvedAt = st == Status.RESOLVED ? (old.resolvedAt() > 0 ? old.resolvedAt() : now) : 0;
        items.set(index, new Incident(old.id(), old.key(), old.auto(), t, NameRules.text(text, MAX_TEXT), st, imp, old.createdAt(), now, resolvedAt, old.by()));
        save();
        return new Result(true, "Incident saved.", id);
    }

    public synchronized Result resolve(String id, long now) {
        int index = indexOf(id);
        if (index < 0) {
            return new Result(false, "Incident not found.", id);
        }
        Incident old = items.get(index);
        if (old.status() == Status.RESOLVED) {
            return new Result(true, "Already resolved.", id);
        }
        items.set(index, new Incident(old.id(), old.key(), old.auto(), old.title(), old.text(), Status.RESOLVED, old.impact(), old.createdAt(), now, now, old.by()));
        save();
        return new Result(true, "Incident resolved.", id);
    }

    public synchronized Result delete(String id) {
        boolean removed = items.removeIf(i -> i.id().equals(id));
        if (removed) {
            save();
        }
        return new Result(removed, removed ? "Incident deleted." : "Incident not found.", id);
    }

    /** Opens an automatic incident unless one with the same key is open already. Returns the new id or empty. */
    public synchronized Optional<String> openAuto(String key, String title, String text, Impact impact, long now) {
        for (Incident i : items) {
            if (i.auto() && i.key().equals(key) && i.status().open()) {
                return Optional.empty();
            }
        }
        Incident created = new Incident(UUID.randomUUID().toString().substring(0, 8), key, true, NameRules.line(title, MAX_TITLE),
                NameRules.text(text, MAX_TEXT), Status.INVESTIGATING, impact, now, now, 0, "automatic");
        items.add(0, created);
        trim();
        save();
        return Optional.of(created.id());
    }

    /** An automatic incident that is already over (for example an outage found after a restart). Same key may repeat. */
    public synchronized String addResolved(String key, String title, String text, Impact impact, long start, long end) {
        Incident created = new Incident(UUID.randomUUID().toString().substring(0, 8), key, true, NameRules.line(title, MAX_TITLE),
                NameRules.text(text, MAX_TEXT), Status.RESOLVED, impact, start, end, end, "automatic");
        items.add(0, created);
        trim();
        save();
        return created.id();
    }

    /** Resolves the open automatic incident with this key; true when one was resolved. */
    public synchronized boolean resolveAuto(String key, long now) {
        boolean changed = false;
        for (int n = 0; n < items.size(); n++) {
            Incident i = items.get(n);
            if (i.auto() && i.key().equals(key) && i.status().open()) {
                items.set(n, new Incident(i.id(), i.key(), true, i.title(), i.text(), Status.RESOLVED, i.impact(), i.createdAt(), now, now, i.by()));
                changed = true;
            }
        }
        if (changed) {
            save();
        }
        return changed;
    }

    public synchronized boolean hasOpenAuto(String key) {
        return items.stream().anyMatch(i -> i.auto() && i.key().equals(key) && i.status().open());
    }

    public synchronized List<Incident> all() {
        return List.copyOf(items);
    }

    public synchronized Optional<Incident> find(String id) {
        int index = indexOf(id);
        return index < 0 ? Optional.empty() : Optional.of(items.get(index));
    }

    /** Open incidents plus the ones resolved within {@code keepDays}, newest first, at most {@code limit}. */
    public synchronized List<Incident> visible(long now, int keepDays, int limit) {
        long cutoff = now - keepDays * 86_400_000L;
        List<Incident> out = new ArrayList<>();
        for (Incident i : items) {
            if (i.status().open() || i.resolvedAt() >= cutoff) {
                out.add(i);
            }
        }
        out.sort(Comparator.comparingLong(Incident::createdAt).reversed());
        return out.size() > limit ? new ArrayList<>(out.subList(0, limit)) : out;
    }

    public synchronized int openCount() {
        return (int) items.stream().filter(i -> i.status().open()).count();
    }

    private int indexOf(String id) {
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).id().equals(id)) {
                return i;
            }
        }
        return -1;
    }

    private void trim() {
        while (items.size() > MAX_KEPT) {
            int drop = -1;
            for (int i = items.size() - 1; i >= 0; i--) {
                if (!items.get(i).status().open()) {
                    drop = i;
                    break;
                }
            }
            items.remove(drop >= 0 ? drop : items.size() - 1);
        }
    }
}
