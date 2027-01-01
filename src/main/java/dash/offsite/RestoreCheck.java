package dash.offsite;

import dash.mcp.McpJson;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * The checks of the offsite restore test, run on a decrypted backup archive without touching the live server: every archive
 * entry reads cleanly (CRC), the files that matter are unpacked into a work folder (server.properties, level.dat, configuration
 * files), the world is present (level.dat, region files), level.dat is a readable NBT file and the configuration parses.
 * Platform free; the same idea as the "restore drill" on the maintenance page, but on the real bytes that came back from the
 * offsite copy.
 */
public final class RestoreCheck {
    private static final long MAX_TOTAL = 64L << 30;
    private static final int MAX_ENTRIES = 500_000;
    private static final long ESSENTIAL_BUDGET = 128L << 20;
    private static final long ESSENTIAL_FILE = 8L << 20;
    private static final Pattern ESSENTIAL = Pattern.compile("(server\\.properties|pumpkin\\.toml|bukkit\\.yml|spigot\\.yml|paper\\.yml|ops\\.json|whitelist\\.json|banned-[a-z-]+\\.json"
            + "|[^/]+/level\\.dat|config/[^/]+(/[^/]+)*\\.(yml|yaml|json|properties|toml)|plugins/[^/]+/config\\.ya?ml)");
    private static final Pattern REGION = Pattern.compile("([^/]+)/(?:.+/)?region/r\\.-?\\d+\\.-?\\d+\\.(?:mc[ar]|pump)");

    private RestoreCheck() {
    }

    public record Step(String name, boolean ok, String detail) {
    }

    public record Report(boolean pass, List<Step> steps, int entries, long uncompressedBytes) {
    }

    public static Report run(Path zip, Path workDir) {
        List<Step> steps = new ArrayList<>();
        Set<String> names = new HashSet<>();
        Map<String, Integer> regions = new LinkedHashMap<>();
        Set<String> extracted = new HashSet<>();
        int entries = 0;
        long total = 0;
        long essentialBytes = 0;
        try {
            Files.createDirectories(workDir);
            try (ZipInputStream in = new ZipInputStream(Files.newInputStream(zip))) {
                ZipEntry entry;
                byte[] buffer = new byte[64 * 1024];
                while ((entry = in.getNextEntry()) != null) {
                    String name = entry.getName();
                    if (++entries > MAX_ENTRIES) {
                        throw new IOException("The archive has too many entries.");
                    }
                    Path dest = workDir.resolve(name).normalize();
                    if (name.indexOf('\0') >= 0 || name.startsWith("/") || name.contains("..") || !dest.startsWith(workDir.normalize())) {
                        throw new IOException("The archive contains an unsafe path.");
                    }
                    if (!names.add(name)) {
                        throw new IOException("The archive contains a duplicate entry (" + clip(name) + ").");
                    }
                    if (entry.isDirectory()) {
                        in.closeEntry();
                        continue;
                    }
                    var m = REGION.matcher(name);
                    if (m.matches()) {
                        regions.merge(m.group(1), 1, Integer::sum);
                    }
                    boolean keep = ESSENTIAL.matcher(name).matches();
                    java.io.OutputStream out = null;
                    long size = 0;
                    try {
                        if (keep) {
                            Files.createDirectories(dest.getParent());
                            out = Files.newOutputStream(dest);
                        }
                        int n;
                        while ((n = in.read(buffer)) > 0) {
                            size += n;
                            total += n;
                            if (total > MAX_TOTAL) {
                                throw new IOException("The archive expands beyond the safety limit.");
                            }
                            if (out != null) {
                                if (size > ESSENTIAL_FILE || essentialBytes + size > ESSENTIAL_BUDGET) {
                                    out.close();
                                    out = null;
                                    Files.deleteIfExists(dest);
                                    keep = false;
                                } else {
                                    out.write(buffer, 0, n);
                                }
                            }
                        }
                    } finally {
                        if (out != null) {
                            out.close();
                        }
                    }
                    if (keep) {
                        essentialBytes += size;
                        extracted.add(name);
                    }
                    in.closeEntry();
                }
            }
            steps.add(new Step("Archive integrity", true, entries + " entries read, " + total + " bytes, every checksum matches"));
        } catch (IOException ex) {
            steps.add(new Step("Archive integrity", false, "The archive is damaged or unsafe: " + clip(ex.getMessage())));
            return new Report(false, steps, entries, total);
        }

        // server.properties and the level name
        String level = "world";
        Path props = workDir.resolve("server.properties");
        if (extracted.contains("pumpkin.toml")) {
            try {
                dash.pumpkin.PumpkinToml config = dash.pumpkin.PumpkinToml.read(workDir.resolve("pumpkin.toml"));
                level = config.get("", "default_level_name", "world");
                steps.add(new Step("pumpkin.toml", true, "level-name=" + clip(level)));
            } catch (IOException | RuntimeException ex) {
                steps.add(new Step("pumpkin.toml", false, "Cannot be parsed: " + clip(ex.getMessage())));
            }
        } else if (extracted.contains("server.properties")) {
            try (InputStream in = Files.newInputStream(props)) {
                Properties p = new Properties();
                p.load(in);
                String configured = p.getProperty("level-name", "world").trim();
                level = configured.isEmpty() ? "world" : configured;
                steps.add(new Step("server.properties", true, p.size() + " settings, level-name=" + clip(level)));
            } catch (IOException | IllegalArgumentException ex) {
                steps.add(new Step("server.properties", false, "Cannot be parsed: " + clip(ex.getMessage())));
            }
        } else {
            steps.add(new Step("server.properties", false, "The file is missing from the backup."));
        }

        // world files
        boolean hasLevelDat = extracted.contains(level + "/level.dat");
        int regionCount = regions.getOrDefault(level, 0);
        steps.add(new Step("World files present", hasLevelDat && regionCount > 0,
                hasLevelDat && regionCount > 0 ? "World \"" + clip(level) + "\": level.dat and " + regionCount + " region file(s)"
                        : "World \"" + clip(level) + "\": " + (hasLevelDat ? "" : "level.dat missing; ") + (regionCount > 0 ? "" : "no region files")));

        // level.dat
        if (hasLevelDat) {
            try {
                steps.add(new Step("level.dat readable", true, nbtSummary(workDir.resolve(level + "/level.dat"))));
            } catch (IOException | RuntimeException ex) {
                steps.add(new Step("level.dat readable", false, "Cannot be read: " + clip(ex.getMessage())));
            }
        } else {
            steps.add(new Step("level.dat readable", false, "There is no level.dat to read."));
        }

        // configuration files
        int ok = 0;
        List<String> bad = new ArrayList<>();
        for (String name : new java.util.TreeSet<>(extracted)) {
            String lower = name.toLowerCase(java.util.Locale.ROOT);
            if (name.equals("server.properties") || name.equals("pumpkin.toml") || lower.endsWith("level.dat")) {
                continue;
            }
            try {
                byte[] data = Files.readAllBytes(workDir.resolve(name));
                if (lower.endsWith(".json")) {
                    McpJson.parse(strictUtf8(data));
                } else if (lower.endsWith(".properties")) {
                    new Properties().load(new ByteArrayInputStream(data));
                } else {
                    yamlLint(strictUtf8(data));
                }
                ok++;
            } catch (IOException | RuntimeException ex) {
                bad.add(name + " (" + clip(ex.getMessage()) + ")");
            }
        }
        steps.add(new Step("Configuration parses", bad.isEmpty(), bad.isEmpty() ? ok + " configuration file(s) parse" : "Problems: " + String.join("; ", bad.subList(0, Math.min(5, bad.size())))));
        boolean pass = steps.stream().allMatch(Step::ok);
        return new Report(pass, steps, entries, total);
    }

    static String strictUtf8(byte[] data) throws CharacterCodingException {
        return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(data)).toString();
    }

    /** A light lint: no NUL, no tab indentation. The panel has no YAML parser on every platform. */
    static void yamlLint(String text) {
        if (text.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("binary data");
        }
        int line = 1;
        for (String l : text.split("\n", -1)) {
            if (l.startsWith("\t") || l.matches("^ *\\t.*")) {
                throw new IllegalArgumentException("tab indentation in line " + line);
            }
            line++;
        }
    }

    static String clip(String text) {
        if (text == null) {
            return "unknown";
        }
        String t = text.replaceAll("[\\r\\n\\t]+", " ").trim();
        return t.length() > 160 ? t.substring(0, 160) : t;
    }

    // ------------------------------------------------------------------ NBT

    /** Reads a gzip NBT file: root compound with a "Data" compound; returns a one-line summary. */
    static String nbtSummary(Path file) throws IOException {
        try (DataInputStream in = new DataInputStream(new java.io.BufferedInputStream(new GZIPInputStream(Files.newInputStream(file))))) {
            Budget budget = new Budget();
            int type = in.readUnsignedByte();
            if (type != 10) {
                throw new IOException("the root tag is not a compound");
            }
            in.readUTF();
            String levelName = null;
            Integer dataVersion = null;
            boolean data = false;
            while (true) {
                int t = in.readUnsignedByte();
                if (t == 0) {
                    break;
                }
                String name = in.readUTF();
                if (t == 10 && name.equals("Data")) {
                    data = true;
                    while (true) {
                        int t2 = in.readUnsignedByte();
                        if (t2 == 0) {
                            break;
                        }
                        String name2 = in.readUTF();
                        if (t2 == 8 && name2.equals("LevelName")) {
                            levelName = in.readUTF();
                        } else if (t2 == 3 && name2.equals("DataVersion")) {
                            dataVersion = in.readInt();
                        } else {
                            skip(in, t2, budget, 0);
                        }
                    }
                } else {
                    skip(in, t, budget, 0);
                }
            }
            if (!data) {
                throw new IOException("no Data compound");
            }
            return "NBT parsed" + (levelName == null ? "" : ", LevelName \"" + clip(levelName) + "\"") + (dataVersion == null ? "" : ", DataVersion " + dataVersion);
        }
    }

    private static final class Budget {
        long left = 64L << 20;

        void use(long n) throws IOException {
            left -= n;
            if (left < 0) {
                throw new IOException("the NBT data is too large");
            }
        }
    }

    private static void skip(DataInputStream in, int type, Budget budget, int depth) throws IOException {
        if (depth > 64) {
            throw new IOException("the NBT data is nested too deeply");
        }
        switch (type) {
            case 1 -> skipBytes(in, 1, budget);
            case 2 -> skipBytes(in, 2, budget);
            case 3, 5 -> skipBytes(in, 4, budget);
            case 4, 6 -> skipBytes(in, 8, budget);
            case 7 -> skipBytes(in, Math.max(0, in.readInt()), budget);
            case 8 -> skipBytes(in, in.readUnsignedShort(), budget);
            case 9 -> {
                int elementType = in.readUnsignedByte();
                int length = in.readInt();
                if (length < 0 || (elementType == 0 && length > 0)) {
                    throw new IOException("a list is damaged");
                }
                for (int i = 0; i < length; i++) {
                    skip(in, elementType, budget, depth + 1);
                }
            }
            case 10 -> {
                while (true) {
                    int t = in.readUnsignedByte();
                    if (t == 0) {
                        return;
                    }
                    in.readUTF();
                    skip(in, t, budget, depth + 1);
                }
            }
            case 11 -> skipBytes(in, 4L * Math.max(0, in.readInt()), budget);
            case 12 -> skipBytes(in, 8L * Math.max(0, in.readInt()), budget);
            default -> throw new IOException("an unknown tag type " + type);
        }
    }

    private static void skipBytes(DataInputStream in, long n, Budget budget) throws IOException {
        budget.use(n);
        long left = n;
        while (left > 0) {
            int skipped = in.skipBytes((int) Math.min(left, Integer.MAX_VALUE));
            if (skipped <= 0) {
                if (in.read() < 0) {
                    throw new IOException("unexpected end of the NBT data");
                }
                skipped = 1;
            }
            left -= skipped;
        }
    }
}
