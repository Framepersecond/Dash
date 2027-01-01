package dash.pumpkin;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

/**
 * Looks into a plugin before Pumpkin does. PatchBukkit translates Paper plugins while it loads them, so nothing in the jar has to be
 * changed; what can be said beforehand is whether the plugin uses parts that Pumpkin does not have. A guess, never a promise.
 */
public final class PluginCheck {
    public enum Level {
        GOOD("Should work", "ok"), CARE("May have problems", "warn"), BAD("Will probably not work", "err");

        public final String label;
        public final String tone;

        Level(String label, String tone) {
            this.label = label;
            this.tone = tone;
        }
    }

    public record Result(String name, String version, Level level, boolean tested, List<String> notes) {
    }

    static final String TESTED = "This plugin was already tried on Pumpkin: it starts and answers its commands.";
    static final String INTERNAL = "It uses internal parts of the Paper server. Pumpkin only imitates them.";
    static final String CREATES = "It can create monsters, items or explosions. Pumpkin can crash when a plugin does that.";
    static final String WORLDS = "It creates or loads worlds. Pumpkin does not let plugins do that yet.";
    static final String PACKETS = "It works directly on the network connection of the players. That often fails on Pumpkin.";
    static final String NEEDS = "It needs the plugin {0}, which is not installed.";
    static final String JAVA = "It needs Java {0}, but Pumpkin runs its plugins on Java {1}.";
    static final String API = "It was made for Minecraft {0}, which is newer than this server.";
    static final String CLEAN = "Nothing was found that Pumpkin is known not to support.";
    static final List<String> TEXTS = List.of(TESTED, INTERNAL, CREATES, WORLDS, PACKETS, NEEDS, JAVA, API, CLEAN,
            Level.GOOD.label, Level.CARE.label, Level.BAD.label);

    /** Tried by hand on Pumpkin with a player: name in the plugin.yml and address on Modrinth. */
    private static final Map<String, String> TRIED = Map.ofEntries(Map.entry("luckperms", "luckperms"), Map.entry("essentials", "essentialsx"),
            Map.entry("viaversion", "viaversion"), Map.entry("worldedit", "worldedit"), Map.entry("worldguard", "worldguard"),
            Map.entry("coreprotect", "coreprotect"), Map.entry("chunky", "chunky"), Map.entry("decentholograms", "decentholograms"),
            Map.entry("tab", "tab-was-taken"), Map.entry("placeholderapi", "placeholderapi"), Map.entry("veinminer", "veinminer"));
    private static final Set<String> PACKET_PLUGINS = Set.of("packetevents", "protocollib");
    private static final long MAX_CLASS = 4L << 20;
    private static final long MAX_TOTAL = 400L << 20;

    private PluginCheck() {
    }

    /** Whether a project was tried by hand. */
    static boolean known(String slug) {
        return slug != null && TRIED.containsValue(slug.toLowerCase(Locale.ROOT));
    }

    /**
     * @param installed names of the plugins that are there, in lower case
     * @param java      Java version Pumpkin runs its plugins on
     * @param game      Minecraft version of the server
     */
    public static Result check(Path jar, Set<String> installed, int java, String game) throws IOException {
        return check(jar, installed, java, game, null, null);
    }

    /**
     * @param exact the entry of the index for exactly this file, or null
     * @param other the entry for another version of the plugin, or null
     */
    static Result check(Path jar, Set<String> installed, int java, String game, PluginIndex.Entry exact, PluginIndex.Entry other) throws IOException {
        Scan scan = new Scan();
        String yml;
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            yml = text(zip, "paper-plugin.yml");
            boolean paper = yml != null;
            if (!paper) {
                yml = text(zip, "plugin.yml");
            }
            if (yml == null) {
                throw new IOException("no plugin.yml");
            }
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry e = entries.nextElement();
                if (e.getName().endsWith(".class") || e.getName().endsWith(".jar")) {
                    try (InputStream in = zip.getInputStream(e)) {
                        scan.entry(e.getName(), in, 0);
                    }
                }
            }
            return judge(yml, paper, scan, installed, java, game, exact, other);
        }
    }

    private static Result judge(String yml, boolean paper, Scan scan, Set<String> installed, int java, String game, PluginIndex.Entry exact, PluginIndex.Entry other) {
        String name = value(yml, "name");
        String key = name.toLowerCase(Locale.ROOT);
        boolean tested = TRIED.containsKey(key);
        List<String> bad = new ArrayList<>();
        List<String> care = new ArrayList<>();
        List<String> extra = new ArrayList<>();
        List<String> needs = paper ? paperDepends(yml) : list(yml, "depend");
        for (String need : needs) {
            if (!installed.contains(need.toLowerCase(Locale.ROOT)) && (exact == null || exact.outcome() != PluginIndex.Outcome.NEEDS || exact.needs().stream().noneMatch(need::equalsIgnoreCase))) {
                bad.add(NEEDS.replace("{0}", need));
            }
        }
        if (scan.major > java + 44) {
            bad.add(JAVA.replace("{0}", String.valueOf(scan.major - 44)).replace("{1}", String.valueOf(java)));
        }
        String api = value(yml, "api-version");
        if (newer(api, game)) {
            bad.add(API.replace("{0}", api));
        }
        if (exact != null && exact.outcome() == PluginIndex.Outcome.NEEDS) { // it never ran without them, so what it uses still counts
            for (String need : exact.needs()) {
                if (!installed.contains(need.toLowerCase(Locale.ROOT))) {
                    bad.add(PluginIndex.GONE.replace("{0}", need));
                }
            }
        }
        boolean tried = !tested && exact != null && exact.outcome() != PluginIndex.Outcome.NEEDS;
        if (tried) { // seen beats guessed
            (switch (PluginIndex.level(exact)) {
                case GOOD -> new ArrayList<String>();
                case CARE -> care;
                case BAD -> bad;
            }).addAll(PluginIndex.notes(exact));
            for (String need : exact.needs()) {
                if (!installed.contains(need.toLowerCase(Locale.ROOT)) && needs.stream().noneMatch(need::equalsIgnoreCase)) {
                    care.add(PluginIndex.NEEDED.replace("{0}", need));
                }
            }
        } else if (!tested) {
            if (scan.worlds) {
                bad.add(WORLDS);
            }
            if (scan.packetClasses > 50 || needs.stream().anyMatch(n -> PACKET_PLUGINS.contains(n.toLowerCase(Locale.ROOT))) || PACKET_PLUGINS.contains(key)) {
                care.add(PACKETS);
            }
            if (scan.internal) {
                care.add(INTERNAL);
            }
        }
        if (!tested && exact == null && other != null) {
            switch (other.outcome()) {
                case WORKS -> extra.add(PluginIndex.OTHER);
                case ERRORS, FAILS, CRASH -> care.add(PluginIndex.OTHER_BAD);
                default -> { // says nothing about Pumpkin
                }
            }
        }
        if (scan.creates) {
            care.add(CREATES);
        }
        boolean works = tested || tried && exact.outcome() == PluginIndex.Outcome.WORKS && care.stream().allMatch(CREATES::equals);
        Level level = !bad.isEmpty() ? Level.BAD : works || care.isEmpty() ? Level.GOOD : Level.CARE;
        List<String> notes = new ArrayList<>();
        if (tested) {
            notes.add(TESTED);
        } else if (tried && exact.outcome() == PluginIndex.Outcome.WORKS) {
            notes.addAll(PluginIndex.notes(exact));
        }
        notes.addAll(extra);
        notes.addAll(bad);
        notes.addAll(care);
        if (notes.isEmpty()) {
            notes.add(CLEAN);
        }
        return new Result(name, value(yml, "version"), level, tested || tried, List.copyOf(notes));
    }

    private static final class Scan {
        boolean internal;
        boolean creates;
        boolean worlds;
        int packetClasses;
        int major;
        long total;

        void entry(String name, InputStream in, int depth) throws IOException {
            if (total > MAX_TOTAL) {
                return;
            }
            if (name.endsWith(".class")) {
                if (name.toLowerCase(Locale.ROOT).contains("packetevents")) {
                    packetClasses++;
                }
                byte[] data = in.readNBytes((int) MAX_CLASS);
                total += data.length;
                if (data.length >= 8 && !name.startsWith("META-INF/") && !name.endsWith("module-info.class")) {
                    major = Math.max(major, (data[6] & 255) << 8 | data[7] & 255);
                }
                // names of classes and methods stand in the file as plain text
                String text = new String(data, StandardCharsets.ISO_8859_1);
                internal |= text.contains("net/minecraft/") || text.contains("org/bukkit/craftbukkit");
                worlds |= text.contains("org/bukkit/WorldCreator");
                creates |= text.contains("org/bukkit/") && (text.contains("spawnEntity") || text.contains("dropItem") || text.contains("createExplosion") || text.contains("strikeLightning"));
            } else if (depth == 0) {
                byte[] inner = in.readNBytes(64 << 20);
                total += inner.length;
                try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(inner))) {
                    for (ZipEntry e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) {
                        if (e.getName().endsWith(".class")) {
                            entry(e.getName(), zip, 1);
                        }
                    }
                }
            }
        }
    }

    private static String text(ZipFile zip, String name) throws IOException {
        ZipEntry e = zip.getEntry(name);
        if (e == null) {
            return null;
        }
        try (InputStream in = zip.getInputStream(e)) {
            return new String(in.readNBytes(1 << 20), StandardCharsets.UTF_8);
        }
    }

    /** A plain value at the top level of the file. */
    static String value(String yml, String key) {
        Matcher m = Pattern.compile("(?m)^" + Pattern.quote(key) + "\\s*:[ \\t]*(.*)$").matcher(yml);
        return m.find() ? plain(m.group(1)) : "";
    }

    private static String plain(String raw) {
        String s = raw.strip();
        if (s.length() > 1 && (s.charAt(0) == '"' || s.charAt(0) == '\'') && s.indexOf(s.charAt(0), 1) > 0) {
            return s.substring(1, s.indexOf(s.charAt(0), 1));
        }
        int comment = s.indexOf(" #");
        return (comment < 0 ? s : s.substring(0, comment)).strip();
    }

    /** {@code depend: [A, B]} or one name per line. */
    static List<String> list(String yml, String key) {
        List<String> out = new ArrayList<>();
        String[] lines = yml.split("\\R", -1);
        for (int i = 0; i < lines.length; i++) {
            if (!lines[i].matches(Pattern.quote(key) + "\\s*:.*")) {
                continue;
            }
            String rest = lines[i].substring(lines[i].indexOf(':') + 1).strip();
            while (rest.startsWith("[") && !rest.contains("]") && i + 1 < lines.length) {
                rest += lines[++i];
            }
            if (rest.startsWith("[")) {
                int end = rest.indexOf(']');
                for (String part : rest.substring(1, end < 0 ? rest.length() : end).split(",")) {
                    if (!plain(part).isEmpty()) {
                        out.add(plain(part));
                    }
                }
            } else {
                while (i + 1 < lines.length && lines[i + 1].matches("\\s*-\\s+\\S.*")) {
                    out.add(plain(lines[++i].strip().substring(1)));
                }
            }
            break;
        }
        return out;
    }

    /** {@code dependencies: server: Name: required: true} of a paper-plugin.yml; required is what counts when nothing is said. */
    static List<String> paperDepends(String yml) {
        List<String> out = new ArrayList<>();
        boolean dependencies = false;
        boolean server = false;
        int level = -1;
        String current = null;
        for (String line : yml.split("\\R")) {
            if (line.isBlank() || line.strip().startsWith("#")) {
                continue;
            }
            int indent = line.length() - line.stripLeading().length();
            String t = line.strip();
            if (indent == 0) {
                dependencies = t.startsWith("dependencies:");
                server = false;
                current = null;
            } else if (dependencies && t.equals("server:")) {
                server = true;
                level = -1;
            } else if (dependencies && t.equals("bootstrap:")) {
                server = false;
            } else if (server && t.contains(":")) {
                if (level < 0) {
                    level = indent;
                }
                if (indent == level) {
                    current = plain(t.substring(0, t.indexOf(':')));
                    out.add(current);
                } else if (t.matches("required\\s*:\\s*false.*")) {
                    out.remove(current);
                }
            }
        }
        return out;
    }

    static boolean newer(String wanted, String game) {
        if (!wanted.matches("\\d+(\\.\\d+)*") || game == null) {
            return false;
        }
        String[] a = wanted.split("\\.");
        String[] b = game.replaceAll("[^0-9.].*", "").split("\\.");
        for (int i = 0; i < a.length; i++) {
            int x = a[i].length() > 6 ? 0 : Integer.parseInt(a[i]);
            int y = i < b.length && !b[i].isEmpty() && b[i].length() < 7 ? Integer.parseInt(b[i]) : 0;
            if (x != y) {
                return x > y;
            }
        }
        return false;
    }
}
