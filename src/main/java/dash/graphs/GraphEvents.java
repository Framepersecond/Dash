package dash.graphs;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What happened on the server, for the time axis of the graphs. Platform free.
 *
 * <p>Starts and stops are written to a small file of their own ({@code graph-events.json}, at most {@value #MAX_STORED} entries).
 * Backups and changes are not stored a second time: the caller passes them in from the backup folder and the audit log.</p>
 */
public final class GraphEvents {
    static final int MAX_STORED = 300;
    /** More markers than this would only be noise; the newest win. */
    static final int MAX_SHOWN = 80;

    public enum Kind {
        START, CRASH, RESTART, STOP, RELOAD, BACKUP, PLUGIN, SETTING;

        public String id() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    /** {@code detail} is a plugin, setting or file name (may be empty), {@code seconds} the time offline of a restart (0 = unknown). */
    public record Event(long at, Kind kind, String detail, long seconds, int count) {
        public Event(long at, Kind kind, String detail) {
            this(at, kind, detail == null ? "" : detail, 0, 1);
        }
    }

    private record Mark(long at, boolean start, boolean reload, long jvm) {
    }

    private final Path file;
    private final List<Mark> marks = new ArrayList<>();

    public GraphEvents(Path file) {
        this.file = file;
        load();
    }

    /** The plugin came up in the Java process that started at {@code jvm}. */
    public synchronized void started(long now, long jvm) {
        Mark last = marks.isEmpty() ? null : marks.get(marks.size() - 1);
        if (last != null && last.jvm == jvm) {
            if (!last.start) marks.remove(marks.size() - 1);
            marks.add(new Mark(now, true, true, jvm));
        } else {
            marks.add(new Mark(now, true, false, jvm));
        }
        save();
    }

    public synchronized void stopped(long now, long jvm) {
        marks.add(new Mark(now, false, false, jvm));
        save();
    }

    /** Starts, stops, restarts and reloads since {@code from}, oldest first. */
    public synchronized List<Event> since(long from) {
        List<Event> out = new ArrayList<>();
        for (int i = 0; i < marks.size(); i++) {
            Mark m = marks.get(i);
            Mark before = i == 0 ? null : marks.get(i - 1);
            Mark after = i + 1 == marks.size() ? null : marks.get(i + 1);
            Event e;
            if (!m.start) {
                // a stop that was followed by a start within ten minutes is told once, as a restart
                if (after != null && after.start && after.at - m.at <= RESTART_WITHIN) continue;
                e = new Event(m.at, Kind.STOP, "");
            } else if (m.reload) {
                e = new Event(m.at, Kind.RELOAD, "");
            } else if (before != null && before.start) {
                e = new Event(m.at, Kind.CRASH, "");
            } else if (before != null && m.at - before.at <= RESTART_WITHIN) {
                e = new Event(m.at, Kind.RESTART, "", Math.max(1, (m.at - before.at) / 1000), 1);
            } else {
                e = new Event(m.at, Kind.START, "");
            }
            if (e.at >= from) out.add(e);
        }
        return out;
    }

    private static final long RESTART_WITHIN = 10 * 60_000L;

    private static final java.util.Map<String, Kind> ACTIONS = java.util.Map.ofEntries(
            java.util.Map.entry("PLUGIN_ENABLE", Kind.PLUGIN), java.util.Map.entry("PLUGIN_DISABLE", Kind.PLUGIN),
            java.util.Map.entry("PLUGIN_DELETE", Kind.PLUGIN), java.util.Map.entry("PLUGIN_BROWSER_INSTALL", Kind.PLUGIN),
            java.util.Map.entry("UPLOAD_PLUGIN", Kind.PLUGIN), java.util.Map.entry("UPLOAD_MOD", Kind.PLUGIN),
            java.util.Map.entry("SETTING_CHANGE", Kind.SETTING), java.util.Map.entry("DATAPACK_TOGGLE", Kind.SETTING),
            java.util.Map.entry("DATAPACK_DELETE", Kind.SETTING), java.util.Map.entry("UPLOAD_DATAPACK", Kind.SETTING),
            java.util.Map.entry("FILE_EDIT", Kind.SETTING),
            // the names the mod loaders' panel writes
            java.util.Map.entry("MOD_DELETE", Kind.PLUGIN), java.util.Map.entry("MOD_UPLOAD", Kind.PLUGIN),
            java.util.Map.entry("MOD_BROWSER_INSTALL", Kind.PLUGIN), java.util.Map.entry("DATAPACK_UPLOAD", Kind.SETTING),
            java.util.Map.entry("GAMERULE", Kind.SETTING));

    /** The audit actions worth a marker. */
    public static List<String> auditActions() {
        return List.copyOf(ACTIONS.keySet());
    }

    private static final Pattern NAMED = Pattern.compile("^(?:Plugin|Mod|File|Modified): (.+?)(?: sha256=.*)?(?: from \\S*)?$");
    private static final Pattern PLUGIN_KEY = Pattern.compile("(?:^| )plugin=(.+?) file=");
    private static final Pattern FILE_KEY = Pattern.compile("(?:^| )file=(.+?) (?:host|sha256|ip)=");
    private static final Pattern MOD_KEY = Pattern.compile("^user=.*? (?:mod|pack|rule)=(.+?) (?:removed|enable|value|ip)=");
    private static final Pattern VALUE = Pattern.compile("^([^=]{1,80}?) = ");
    private static final Pattern CONFIG_FILE = Pattern.compile("(?i).+\\.(ya?ml|properties|json5?|toml|conf|cfg|hocon)$");

    /**
     * Turns an audit entry into a marker, or null when it is not one. Only the name of the changed thing is kept: never who did it
     * and never an address. Without {@code withNames} (the viewer may not read the audit log) the name is left out too.
     */
    public static Event fromAudit(long at, String action, String details, boolean withNames) {
        Kind kind = action == null ? null : ACTIONS.get(action);
        if (kind == null) return null;
        String d = details == null ? "" : details;
        if (d.contains(" success=false") || d.contains(" removed=0 ")) return null;
        // the browser logs every attempt with the sentence it showed: only "Installed ..." changed something
        if (action.endsWith("_BROWSER_INSTALL") && d.contains(" result=") && !d.contains(" result=Installed ")) return null;
        String name = "";
        for (Pattern p : new Pattern[]{NAMED, PLUGIN_KEY, MOD_KEY, FILE_KEY, VALUE}) {
            Matcher m = p.matcher(d);
            if (m.find()) {
                name = m.group(1).trim();
                break;
            }
        }
        if ("FILE_EDIT".equals(action) && !CONFIG_FILE.matcher(name).matches()) return null;
        if (name.length() > 80) name = name.substring(0, 79) + "…";
        return new Event(at, kind, withNames ? name : "");
    }

    /** Sorts, folds the same kind of change within ten minutes into one marker and keeps the newest {@link #MAX_SHOWN}. */
    public static List<Event> tidy(List<Event> in) {
        List<Event> sorted = new ArrayList<>(in);
        sorted.sort(Comparator.comparingLong(Event::at));
        List<Event> out = new ArrayList<>();
        for (Event e : sorted) {
            int j = -1;
            if (e.kind == Kind.PLUGIN || e.kind == Kind.SETTING) {
                for (int i = out.size() - 1; i >= 0 && e.at - out.get(i).at <= RESTART_WITHIN; i--) {
                    if (out.get(i).kind == e.kind) {
                        j = i;
                        break;
                    }
                }
            }
            if (j < 0) {
                out.add(e);
            } else {
                Event o = out.get(j);
                boolean same = o.detail.equals(e.detail);
                out.set(j, new Event(o.at, o.kind, same ? o.detail : "", 0, same ? o.count : o.count + 1));
            }
        }
        return out.size() <= MAX_SHOWN ? out : new ArrayList<>(out.subList(out.size() - MAX_SHOWN, out.size()));
    }

    private void load() {
        try {
            if (!Files.isRegularFile(file) || Files.size(file) > 1024 * 1024) return;
            JsonElement root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));
            for (JsonElement e : root.getAsJsonArray()) {
                JsonObject o = e.getAsJsonObject();
                marks.add(new Mark(o.get("t").getAsLong(), o.get("start").getAsBoolean(), o.has("reload") && o.get("reload").getAsBoolean(),
                        o.get("jvm").getAsLong()));
            }
            marks.sort(Comparator.comparingLong(Mark::at));
        } catch (IOException | RuntimeException ex) {
            marks.clear(); // a damaged file only costs the markers
        }
    }

    private void save() {
        while (marks.size() > MAX_STORED) marks.remove(0);
        JsonArray arr = new JsonArray();
        for (Mark m : marks) {
            JsonObject o = new JsonObject();
            o.addProperty("t", m.at);
            o.addProperty("start", m.start);
            if (m.reload) o.addProperty("reload", true);
            o.addProperty("jvm", m.jvm);
            arr.add(o);
        }
        try {
            writeAtomically(file, arr.toString());
        } catch (IOException ex) {
            // the graphs work without markers
        }
    }

    /** Temp file, then an atomic move: a crash while writing never leaves half a file. */
    public static void writeAtomically(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(temp, text, StandardCharsets.UTF_8);
        try {
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException ex) {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
