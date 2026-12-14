package dash.update;

import dash.mcp.McpJson;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Jobs and small bookkeeping of the update manager in one JSON file, written atomically. Platform free. */
public final class UpdateStore {
    static final int MAX_JOBS = 300;
    static final int MAX_MEMORY = 500;

    private final Path file;
    private final Map<String, UpdateJob> jobs = new LinkedHashMap<>();
    private final Set<String> notified = new LinkedHashSet<>();
    private final Set<String> announced = new LinkedHashSet<>();
    private long lastCheckAt;

    public UpdateStore(Path file) {
        this.file = file;
        load();
    }

    private synchronized void load() {
        if (!Files.isRegularFile(file)) {
            return;
        }
        try {
            Map<String, Object> root = McpJson.parseObject(Files.readString(file, StandardCharsets.UTF_8));
            List<Object> list = McpJson.asArray(root.get("jobs"));
            if (list != null) {
                for (Object o : list) {
                    Map<String, Object> m = McpJson.asObject(o);
                    if (m == null) {
                        continue;
                    }
                    try {
                        UpdateJob job = UpdateJob.fromMap(m);
                        jobs.put(job.id(), job);
                    } catch (RuntimeException ignored) {
                        // a damaged entry is dropped, the rest stays usable
                    }
                }
            }
            lastCheckAt = root.get("lastCheckAt") instanceof Number n ? n.longValue() : 0L;
            addStrings(notified, root.get("notified"));
            addStrings(announced, root.get("announced"));
        } catch (IOException | RuntimeException ex) {
            // An unreadable state file is kept as .bad so nothing is lost, and the manager starts empty.
            try {
                Files.move(file, file.resolveSibling(file.getFileName() + ".bad"), StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException ignored) {
                // nothing more to do
            }
        }
    }

    private static void addStrings(Set<String> target, Object value) {
        List<Object> list = McpJson.asArray(value);
        if (list != null) {
            for (Object o : list) {
                if (o instanceof String s) {
                    target.add(s);
                }
            }
        }
    }

    public synchronized void save() {
        trim();
        List<Object> list = new ArrayList<>();
        for (UpdateJob job : jobs.values()) {
            list.add(job.toMap());
        }
        String json = McpJson.write(McpJson.obj("jobs", list, "lastCheckAt", lastCheckAt,
                "notified", new ArrayList<Object>(notified), "announced", new ArrayList<Object>(announced)));
        try {
            Files.createDirectories(file.getParent());
            Path temp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(temp, json, StandardCharsets.UTF_8);
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ex) {
            throw new IllegalStateException("The update state could not be saved: " + ex.getMessage(), ex);
        }
    }

    private void trim() {
        if (jobs.size() > MAX_JOBS) {
            List<UpdateJob> finished = new ArrayList<>();
            for (UpdateJob j : jobs.values()) {
                if (j.state().finished()) {
                    finished.add(j);
                }
            }
            finished.sort(Comparator.comparingLong(UpdateJob::updatedAt));
            for (UpdateJob j : finished) {
                if (jobs.size() <= MAX_JOBS) {
                    break;
                }
                jobs.remove(j.id());
            }
        }
        while (notified.size() > MAX_MEMORY) {
            notified.remove(notified.iterator().next());
        }
        while (announced.size() > MAX_MEMORY) {
            announced.remove(announced.iterator().next());
        }
    }

    public synchronized void put(UpdateJob job) {
        jobs.put(job.id(), job);
    }

    public synchronized UpdateJob get(String id) {
        return jobs.get(id);
    }

    /** Newest first. */
    public synchronized List<UpdateJob> list() {
        List<UpdateJob> out = new ArrayList<>(jobs.values());
        out.sort(Comparator.comparingLong(UpdateJob::createdAt).reversed());
        return out;
    }

    public synchronized long lastCheckAt() {
        return lastCheckAt;
    }

    public synchronized void lastCheckAt(long value) {
        this.lastCheckAt = value;
    }

    /** True the first time a key is seen (and remembers it). */
    public synchronized boolean firstNotice(String key) {
        return notified.add(key);
    }

    public synchronized boolean firstAnnouncement(String key) {
        return announced.add(key);
    }
}
