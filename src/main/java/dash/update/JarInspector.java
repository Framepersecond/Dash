package dash.update;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Cheap look into a plugin jar without loading any of its code: descriptor fields, declared commands and permissions,
 * and the key paths of the bundled default {@code config.yml}. {@link #diff} turns two of them into the "what changed"
 * list of a trial. The YAML reading is a small indentation scanner, good for the plain mappings plugins use; anything it
 * cannot read is simply absent. Platform free.
 */
public final class JarInspector {
    static final int MAX_ENTRY_BYTES = 1024 * 1024;
    static final int MAX_KEYS = 3000;
    private static final Pattern KEY = Pattern.compile("^([\"']?)([^\\s#\"':\\-][^:\"']*|[^\"']+?)\\1\\s*:(?:\\s.*|$)");

    private JarInspector() {
    }

    public record Info(String name, String version, String main, String apiVersion, List<String> depend, Set<String> commands,
            Set<String> permissions, Set<String> configKeys, boolean hasDescriptor) {
    }

    public record Diff(String oldVersion, String newVersion, List<String> commandsAdded, List<String> commandsRemoved,
            List<String> permissionsAdded, List<String> permissionsRemoved, List<String> configKeysAdded,
            List<String> configKeysRemoved, List<String> dependAdded, boolean apiVersionChanged, String oldApi, String newApi) {
        public boolean isEmpty() {
            return commandsAdded.isEmpty() && commandsRemoved.isEmpty() && permissionsAdded.isEmpty()
                    && permissionsRemoved.isEmpty() && configKeysAdded.isEmpty() && configKeysRemoved.isEmpty()
                    && dependAdded.isEmpty() && !apiVersionChanged;
        }
    }

    public static Info inspect(Path jar) throws IOException {
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            String yml = read(zip, "plugin.yml");
            boolean descriptor = yml != null;
            if (yml == null) {
                yml = read(zip, "paper-plugin.yml");
                descriptor = yml != null;
            }
            if (yml == null) {
                Info mod = inspectMod(zip);
                if (mod != null) {
                    return mod;
                }
                yml = "";
            }
            String config = read(zip, "config.yml");
            return new Info(scalar(yml, "name"), scalar(yml, "version"), scalar(yml, "main"), scalar(yml, "api-version"),
                    list(yml, "depend"), childKeys(yml, "commands"), childKeys(yml, "permissions"),
                    config == null ? Set.of() : keyPaths(config), descriptor);
        }
    }

    /**
     * A mod jar (Fabric {@code fabric.mod.json}, NeoForge {@code META-INF/neoforge.mods.toml}, Forge {@code META-INF/mods.toml}):
     * the mod id is reported as the name, so the same name rule as for plugins (the download is the mod that was installed)
     * works on a mod server. Commands, permissions and config keys are not declared in a mod jar and stay empty. Null when the
     * jar has none of these descriptors.
     */
    private static Info inspectMod(ZipFile zip) throws IOException {
        String json = read(zip, "fabric.mod.json");
        if (json != null) {
            try {
                java.util.Map<String, Object> m = dash.mcp.McpJson.parseObject(json);
                Object id = m.get("id");
                Object version = m.get("version");
                if (id instanceof String s && !s.isBlank()) {
                    return new Info(s.trim(), version instanceof String v ? v.trim() : "", "", "", List.of(), Set.of(), Set.of(), Set.of(), true);
                }
            } catch (RuntimeException ex) {
                // not valid JSON: treated as no descriptor
            }
            return null;
        }
        String toml = read(zip, "META-INF/neoforge.mods.toml");
        if (toml == null) {
            toml = read(zip, "META-INF/mods.toml");
        }
        if (toml == null) {
            return null;
        }
        int table = toml.indexOf("[[mods]]");
        if (table < 0) {
            return null;
        }
        String section = toml.substring(table + 8);
        int next = section.indexOf("\n[");
        if (next >= 0) {
            section = section.substring(0, next);
        }
        String id = tomlString(section, "modId");
        if (id.isEmpty()) {
            return null;
        }
        return new Info(id, tomlString(section, "version"), "", "", List.of(), Set.of(), Set.of(), Set.of(), true);
    }

    private static String tomlString(String section, String key) {
        Matcher m = Pattern.compile("(?m)^\\s*" + Pattern.quote(key) + "\\s*=\\s*[\"']([^\"'\\r\\n]*)[\"']").matcher(section);
        return m.find() ? m.group(1).trim() : "";
    }

    private static String read(ZipFile zip, String name) throws IOException {
        ZipEntry entry = zip.getEntry(name);
        if (entry == null || entry.isDirectory()) {
            return null;
        }
        try (InputStream in = zip.getInputStream(entry)) {
            byte[] data = in.readNBytes(MAX_ENTRY_BYTES + 1);
            if (data.length > MAX_ENTRY_BYTES) {
                return null;
            }
            String text = new String(data, StandardCharsets.UTF_8);
            return text.startsWith("﻿") ? text.substring(1) : text;
        }
    }

    static String scalar(String yaml, String key) {
        Pattern p = Pattern.compile("(?m)^" + Pattern.quote(key) + "\\s*:\\s*['\"]?([^'\"#\\r\\n]*?)['\"]?\\s*(?:#.*)?$");
        Matcher m = p.matcher(yaml);
        return m.find() ? m.group(1).trim() : "";
    }

    static List<String> list(String yaml, String key) {
        List<String> out = new ArrayList<>();
        Matcher inline = Pattern.compile("(?m)^" + Pattern.quote(key) + "\\s*:\\s*\\[([^\\]]*)\\]").matcher(yaml);
        if (inline.find()) {
            for (String part : inline.group(1).split(",")) {
                String p = part.trim().replaceAll("^['\"]|['\"]$", "");
                if (!p.isEmpty()) {
                    out.add(p);
                }
            }
            return out;
        }
        boolean in = false;
        for (String line : yaml.split("\\R")) {
            if (!in) {
                in = line.matches("^" + Pattern.quote(key) + "\\s*:\\s*(#.*)?$");
                continue;
            }
            String t = line.trim();
            if (t.startsWith("- ")) {
                String p = t.substring(2).trim().replaceAll("^['\"]|['\"]$", "");
                if (!p.isEmpty()) {
                    out.add(p);
                }
            } else if (!t.isEmpty() && !t.startsWith("#")) {
                break;
            }
        }
        return out;
    }

    /** Names of the direct children of a top-level mapping ({@code commands:} or {@code permissions:}). */
    static Set<String> childKeys(String yaml, String section) {
        Set<String> out = new TreeSet<>();
        boolean in = false;
        int childIndent = -1;
        for (String raw : yaml.split("\\R")) {
            String line = raw.replace("\t", "  ");
            if (line.isBlank() || line.trim().startsWith("#")) {
                continue;
            }
            int indent = indentOf(line);
            if (!in) {
                in = indent == 0 && line.matches("^" + Pattern.quote(section) + "\\s*:\\s*(#.*)?$");
                continue;
            }
            if (indent == 0) {
                break;
            }
            if (childIndent < 0) {
                childIndent = indent;
            }
            if (indent == childIndent) {
                Matcher m = KEY.matcher(line.trim());
                if (m.find()) {
                    out.add(m.group(2).trim());
                }
            }
        }
        return out;
    }

    /** Dotted key paths of a config.yml (sections and leaves), without list items and comments. */
    static Set<String> keyPaths(String yaml) {
        Set<String> out = new LinkedHashSet<>();
        Deque<Integer> indents = new ArrayDeque<>();
        Deque<String> names = new ArrayDeque<>();
        for (String raw : yaml.split("\\R")) {
            String line = raw.replace("\t", "  ");
            String t = line.trim();
            if (t.isEmpty() || t.startsWith("#") || t.startsWith("- ") || t.startsWith("---")) {
                continue;
            }
            Matcher m = KEY.matcher(t);
            if (!m.find()) {
                continue;
            }
            int indent = indentOf(line);
            while (!indents.isEmpty() && indents.peek() >= indent) {
                indents.pop();
                names.pop();
            }
            StringBuilder path = new StringBuilder();
            for (java.util.Iterator<String> it = names.descendingIterator(); it.hasNext();) {
                path.append(it.next()).append('.');
            }
            String key = m.group(2).trim();
            path.append(key);
            out.add(path.toString());
            indents.push(indent);
            names.push(key);
            if (out.size() >= MAX_KEYS) {
                break;
            }
        }
        return out;
    }

    private static int indentOf(String line) {
        int i = 0;
        while (i < line.length() && line.charAt(i) == ' ') {
            i++;
        }
        return i;
    }

    public static Diff diff(Info oldInfo, Info newInfo) {
        List<String> depends = new ArrayList<>();
        for (String d : newInfo.depend()) {
            if (!oldInfo.depend().contains(d)) {
                depends.add(d);
            }
        }
        boolean api = !oldInfo.apiVersion().equalsIgnoreCase(newInfo.apiVersion());
        return new Diff(oldInfo.version(), newInfo.version(),
                minus(newInfo.commands(), oldInfo.commands()), minus(oldInfo.commands(), newInfo.commands()),
                minus(newInfo.permissions(), oldInfo.permissions()), minus(oldInfo.permissions(), newInfo.permissions()),
                minus(newInfo.configKeys(), oldInfo.configKeys()), minus(oldInfo.configKeys(), newInfo.configKeys()),
                depends, api, oldInfo.apiVersion(), newInfo.apiVersion());
    }

    private static List<String> minus(Set<String> a, Set<String> b) {
        List<String> out = new ArrayList<>();
        for (String s : a) {
            if (!b.contains(s)) {
                out.add(s);
            }
        }
        return out;
    }

    /** Package of the plugin's main class ({@code com.example.plugin}), used to attribute stack traces; "" if unclear. */
    public static String mainPackage(String main) {
        if (main == null) {
            return "";
        }
        int dot = main.lastIndexOf('.');
        return dot > 0 ? main.substring(0, dot) : "";
    }
}
