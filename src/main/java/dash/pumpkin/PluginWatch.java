package dash.pumpkin;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

/**
 * Keeps an eye on new plugins on Pumpkin. A plugin that takes the server down takes Dash down with it, so the start script of NeoDash
 * does the rescue: it leaves a mark before every start, Dash takes the mark away once the server has been up for a while, and when the
 * script still finds it, every jar that is not on Dash's list of good jars is moved to {@code plugins/set-aside}.
 */
public final class PluginWatch {
    public enum State {
        RUNS("Running", "ok"), ERRORS("Reports errors", "warn"), OFF("Did not start", "err"), NEW("Restart needed", "info"), ASIDE("Set aside", "err");

        public final String label;
        public final String tone;

        State(String label, String tone) {
            this.label = label;
            this.tone = tone;
        }
    }

    /** A jar on the server; {@code check} is null when the file cannot be read as a plugin. */
    public record Item(String file, String name, State state, int errors, String firstError, PluginCheck.Result check) {
    }

    /** What the server says about a running plugin. */
    public record Loaded(String name, boolean enabled) {
    }

    static final String GOOD = "pumpkin-good.txt";
    static final String MARK = "pumpkin-starting";
    static final String ASIDE_DIR = "set-aside";
    static final long SETTLED_SECONDS = 60;
    private static final long MAX_LOG = 8L << 20;
    private static final Map<String, Object[]> CHECKED = new ConcurrentHashMap<>();

    private PluginWatch() {
    }

    /** The server came up and stayed up: the jars it was started with are good. */
    public static void settled(Path plugins, Path data, long startedAt) throws IOException {
        List<String> lines = new ArrayList<>();
        for (Path jar : jars(plugins)) {
            if (Files.getLastModifiedTime(jar).toMillis() <= startedAt) { // not one that was installed while the server ran
                lines.add(Files.size(jar) + " " + jar.getFileName());
            }
        }
        Path tmp = Files.writeString(data.resolve(GOOD + ".tmp"), lines.isEmpty() ? "" : String.join("\n", lines) + "\n");
        Files.move(tmp, data.resolve(GOOD), StandardCopyOption.REPLACE_EXISTING);
        stopped(data);
    }

    /** An orderly stop, no matter how early, is no crash. */
    public static void stopped(Path data) throws IOException {
        Files.deleteIfExists(data.resolve(MARK));
    }

    /** Whether the start script does its part. Only NeoDash writes such a script. */
    static boolean guarded(Path root) {
        try {
            return Files.readString(root.resolve("start.sh")).contains(MARK);
        } catch (IOException | RuntimeException ex) {
            return false;
        }
    }

    static List<Path> jars(Path folder) throws IOException {
        if (!Files.isDirectory(folder)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(folder)) {
            return files.filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar") && Files.isRegularFile(p))
                    .sorted((a, b) -> a.getFileName().toString().compareToIgnoreCase(b.getFileName().toString())).toList();
        }
    }

    /** All plugins except Dash; those that were set aside come first. */
    public static List<Item> items(Path root, long startedAt, List<Loaded> loaded, int java, String game) throws IOException {
        Path plugins = root.resolve("plugins");
        Set<String> names = new java.util.HashSet<>();
        loaded.forEach(l -> names.add(l.name().toLowerCase(Locale.ROOT)));
        List<Path> here = jars(plugins);
        for (Path jar : here) { // also those that wait for the restart
            PluginCheck.Result r = check(jar, Set.of(), java, game);
            if (r != null) {
                names.add(r.name().toLowerCase(Locale.ROOT));
            }
        }
        Map<String, String[]> errors = errors(log(root));
        List<Item> out = new ArrayList<>();
        for (Path jar : jars(plugins.resolve(ASIDE_DIR))) {
            PluginCheck.Result r = check(jar, names, java, game);
            out.add(new Item(jar.getFileName().toString(), r == null ? jar.getFileName().toString() : r.name(), State.ASIDE, 0, "", r));
        }
        for (Path jar : here) {
            PluginCheck.Result r = check(jar, names, java, game);
            String name = r == null ? jar.getFileName().toString() : r.name();
            if (name.equalsIgnoreCase("Dash")) {
                continue;
            }
            Loaded running = loaded.stream().filter(l -> l.name().equalsIgnoreCase(name)).findFirst().orElse(null);
            String[] e = errors.getOrDefault(name.toLowerCase(Locale.ROOT), new String[] {"0", ""});
            State state = Files.getLastModifiedTime(jar).toMillis() > startedAt ? State.NEW : running == null || !running.enabled() ? State.OFF
                    : e[0].equals("0") ? State.RUNS : State.ERRORS;
            out.add(new Item(jar.getFileName().toString(), name, state, Integer.parseInt(e[0]), e[1], r));
        }
        return out;
    }

    /** Reading a big plugin takes a second, so the answer is kept as long as the file and the other plugins stay the same. */
    static PluginCheck.Result check(Path jar, Set<String> installed, int java, String game) {
        try {
            String stamp = Files.size(jar) + "|" + Files.getLastModifiedTime(jar).toMillis() + "|" + installed.hashCode() + "|" + java + "|" + game;
            String key = jar.toAbsolutePath() + (installed.isEmpty() ? "|" : "");
            Object[] old = CHECKED.get(key);
            if (old != null && old[0].equals(stamp)) {
                return (PluginCheck.Result) old[1];
            }
            PluginCheck.Result r;
            try {
                r = PluginCheck.check(jar, installed, java, game);
            } catch (IOException | RuntimeException ex) {
                r = null;
            }
            if (CHECKED.size() > 400) {
                CHECKED.clear();
            }
            CHECKED.put(key, new Object[] {stamp, r});
            return r;
        } catch (IOException ex) {
            return null;
        }
    }

    private static List<String> log(Path root) {
        Path file = root.resolve("logs/console.log");
        if (!Files.isRegularFile(file)) {
            file = root.resolve("logs/latest.log");
        }
        List<String> out = new ArrayList<>();
        long read = 0;
        try (BufferedReader in = new BufferedReader(new InputStreamReader(Files.newInputStream(file), StandardCharsets.UTF_8))) {
            for (String line = in.readLine(); line != null && read < MAX_LOG; line = in.readLine()) {
                read += line.length() + 1;
                if (line.contains("Could not pass event") || line.contains("Error occurred while") || line.contains("Could not load") || line.contains("generated an exception")
                        || line.startsWith("java.") || line.contains("Exception:") || line.contains("Error:")) {
                    out.add(line);
                }
            }
        } catch (IOException | RuntimeException ex) {
            return out; // without a log there are simply no counts
        }
        return out;
    }

    private static final java.util.regex.Pattern FAILED = java.util.regex.Pattern.compile(
            "Could not pass event \\S+ to (\\S+)|Error occurred while (?:enabling|disabling) (\\S+)|(?:Task #\\d+ for|Plugin) (\\S+)(?: v\\S+)? generated an exception");

    /** Number of errors and the first one for every plugin (lower case) the server complains about. */
    static Map<String, String[]> errors(List<String> lines) {
        Map<String, String[]> out = new TreeMap<>();
        for (int i = 0; i < lines.size(); i++) {
            var m = FAILED.matcher(lines.get(i));
            if (!m.find()) {
                continue;
            }
            String name = (m.group(1) != null ? m.group(1) : m.group(2) != null ? m.group(2) : m.group(3)).toLowerCase(Locale.ROOT);
            String cause = i + 1 < lines.size() && !FAILED.matcher(lines.get(i + 1)).find() ? lines.get(i + 1).strip() : m.group();
            String[] e = out.computeIfAbsent(name, k -> new String[] {"0", cause.length() > 220 ? cause.substring(0, 220) + "…" : cause});
            e[0] = String.valueOf(Integer.parseInt(e[0]) + 1);
        }
        return out;
    }

    /** Puts a plugin that was set aside back for another try. */
    static boolean retry(Path root, String file) throws IOException {
        Path from = aside(root, file);
        Path to = root.resolve("plugins").resolve(file == null ? "" : file);
        if (from == null || Files.exists(to)) {
            return false;
        }
        Files.move(from, to);
        Files.setLastModifiedTime(to, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis())); // it waits for a restart now
        return true;
    }

    static boolean remove(Path root, String file) throws IOException {
        Path from = aside(root, file);
        return from != null && Files.deleteIfExists(from);
    }

    private static Path aside(Path root, String file) throws IOException {
        for (Path jar : jars(root.resolve("plugins").resolve(ASIDE_DIR))) {
            if (jar.getFileName().toString().equals(file)) {
                return jar;
            }
        }
        return null;
    }
}
