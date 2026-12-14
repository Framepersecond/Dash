package dash.mcp;

import dash.security.PanelFileGuard;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * Read-only access to the server folder for the file tools (platform free).
 *
 * <p>What can never be read or listed: anything outside the server folder (absolute paths, {@code ..}, symbolic
 * links that lead out), the panel's own data folder (password hashes, secrets, databases - {@link PanelFileGuard}),
 * private keys and keystores, {@code .env} files, files whose name says secret, credential or password, version
 * control folders, lock files, binary files. Reads are capped ({@link #MAX_READ} bytes per call, paged with
 * {@code offset}); the caller redacts what is returned.
 */
public final class McpFiles {

    public static final int DEFAULT_READ = 32 * 1024;
    public static final int MAX_READ = 64 * 1024;
    public static final int MAX_LIST = 200;
    private static final int MAX_PATH = 300;
    private static final int SNIFF_BYTES = 8192;

    /** A refusal whose message is safe to show to the caller. */
    public static final class Denied extends Exception {
        public Denied(String message) {
            super(message);
        }
    }

    public record Entry(String name, boolean directory, long size, long modifiedEpochMillis) {
    }

    public record Listing(String path, List<Entry> entries, boolean truncated) {
    }

    public record FileText(String path, long size, long offset, int bytesRead, boolean truncated, long nextOffset,
            String text) {
    }

    private final Path root;
    private final Path panelData;

    public McpFiles(Path serverRoot, Path panelDataDir) {
        this.root = serverRoot;
        this.panelData = panelDataDir;
    }

    // ------------------------------------------------------------------ listing

    public Listing list(String relative) throws Denied {
        Path dir = resolve(relative);
        if (!Files.isDirectory(dir)) {
            throw new Denied("Not a directory. Use read_file for files.");
        }
        List<Entry> entries = new ArrayList<>();
        boolean truncated = false;
        try (Stream<Path> children = Files.list(dir)) {
            List<Path> sorted = children.sorted(Comparator
                    .comparing((Path p) -> !Files.isDirectory(p))
                    .thenComparing(p -> p.getFileName().toString().toLowerCase(Locale.ROOT))).toList();
            for (Path child : sorted) {
                String name = child.getFileName().toString();
                if (blockedName(name) || !visible(child)) {
                    continue;
                }
                if (entries.size() >= MAX_LIST) {
                    truncated = true;
                    break;
                }
                boolean directory = Files.isDirectory(child);
                long size = 0L;
                long modified = 0L;
                try {
                    size = directory ? 0L : Files.size(child);
                    modified = Files.getLastModifiedTime(child).toMillis();
                } catch (IOException ignored) {
                    // an unreadable entry is still listed by name
                }
                entries.add(new Entry(name, directory, size, modified));
            }
        } catch (IOException ex) {
            throw new Denied("The directory could not be read.");
        }
        return new Listing(display(dir), entries, truncated);
    }

    // ------------------------------------------------------------------ reading

    public FileText read(String relative, long offset, int maxBytes) throws Denied {
        Path file = resolve(relative);
        if (Files.isDirectory(file)) {
            throw new Denied("This is a directory. Use list_files.");
        }
        if (!Files.isRegularFile(file)) {
            throw new Denied("Not a regular file.");
        }
        int limit = Math.max(1, Math.min(MAX_READ, maxBytes));
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ)) {
            long size = channel.size();
            ByteBuffer sniff = ByteBuffer.allocate((int) Math.min(SNIFF_BYTES, Math.max(0L, size)));
            channel.read(sniff, 0L);
            if (looksBinary(sniff.array(), sniff.position())) {
                throw new Denied("This is not a text file; only text files can be read.");
            }
            long start = Math.max(0L, Math.min(offset, size));
            int want = (int) Math.min(limit, size - start);
            ByteBuffer buffer = ByteBuffer.allocate(Math.max(0, want));
            long position = start;
            while (buffer.hasRemaining()) {
                int n = channel.read(buffer, position);
                if (n <= 0) {
                    break;
                }
                position += n;
            }
            int length = buffer.position();
            boolean more = start + length < size;
            if (more) {
                length = trimIncompleteUtf8(buffer.array(), length);
            }
            String text = new String(buffer.array(), 0, length, StandardCharsets.UTF_8);
            return new FileText(display(file), size, start, length, more, start + length, text);
        } catch (IOException ex) {
            throw new Denied("The file could not be read.");
        }
    }

    // ------------------------------------------------------------------ rules

    /** Resolves a relative path inside the server folder or says why not. Never reveals paths outside it. */
    Path resolve(String relative) throws Denied {
        String value = relative == null ? "" : relative.trim();
        if (value.length() > MAX_PATH || value.indexOf('\\') >= 0 || value.indexOf(':') >= 0 || value.startsWith("/")) {
            throw new Denied("This path is not allowed. Use a path relative to the server folder, with forward slashes.");
        }
        for (int i = 0; i < value.length(); i++) {
            if (Character.isISOControl(value.charAt(i))) {
                throw new Denied("This path is not allowed.");
            }
        }
        List<String> segments = new ArrayList<>();
        for (String segment : value.split("/")) {
            if (segment.isEmpty() || segment.equals(".")) {
                continue;
            }
            if (segment.equals("..") || segment.endsWith(".") || segment.endsWith(" ")) {
                throw new Denied("This path is not allowed.");
            }
            if (blockedName(segment)) {
                throw new Denied("This file or folder is protected and cannot be read through MCP.");
            }
            segments.add(segment);
        }
        try {
            Path realRoot = root.toRealPath();
            Path target = realRoot;
            for (String segment : segments) {
                target = target.resolve(segment);
            }
            if (!Files.exists(target)) {
                throw new Denied("Not found.");
            }
            Path real = target.toRealPath();
            if (!real.startsWith(realRoot)) {
                throw new Denied("This path is not allowed.");
            }
            if (isPanelData(real)) {
                throw new Denied("The panel's own data (users, secrets, databases, settings) is never available through MCP.");
            }
            // a link inside the folder may point at a protected name
            if (blockedName(real.getFileName() == null ? "" : real.getFileName().toString())) {
                throw new Denied("This file or folder is protected and cannot be read through MCP.");
            }
            return real;
        } catch (IOException ex) {
            throw new Denied("Not found.");
        }
    }

    private boolean isPanelData(Path real) {
        if (panelData == null) {
            return false;
        }
        try {
            return PanelFileGuard.isPanelData(panelData.toRealPath(), real);
        } catch (IOException ex) {
            // the panel folder is missing: nothing of it can be reached; a candidate named like it is still refused
            return real.startsWith(panelData.toAbsolutePath().normalize());
        }
    }

    private boolean visible(Path child) {
        try {
            Path real = child.toRealPath();
            return real.startsWith(root.toRealPath()) && !isPanelData(real);
        } catch (IOException ex) {
            return false;
        }
    }

    /** Names that are never exposed, whatever folder they are in. */
    static boolean blockedName(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        if (n.equals(".git") || n.equals(".svn") || n.equals(".ssh") || n.equals(".gnupg") || n.equals("session.lock")
                || n.startsWith(".env") || n.startsWith("id_rsa") || n.startsWith("id_ed25519") || n.startsWith("id_ecdsa")) {
            return true;
        }
        for (String suffix : List.of(".jks", ".p12", ".pfx", ".pem", ".key", ".keystore", ".lock", ".lck", ".pid", ".kdbx")) {
            if (n.endsWith(suffix)) {
                return true;
            }
        }
        return n.contains("secret") || n.contains("credential") || n.contains("password") || n.contains("passwd");
    }

    private String display(Path path) {
        try {
            Path realRoot = root.toRealPath();
            String rel = realRoot.relativize(path).toString().replace('\\', '/');
            return rel.isEmpty() ? "/" : rel;
        } catch (IOException | IllegalArgumentException ex) {
            return "";
        }
    }

    static boolean looksBinary(byte[] bytes, int length) {
        if (length == 0) {
            return false;
        }
        int control = 0;
        for (int i = 0; i < length; i++) {
            int b = bytes[i] & 0xFF;
            if (b == 0) {
                return true;
            }
            if (b < 0x09 || (b > 0x0D && b < 0x20 && b != 0x1B)) {
                control++;
            }
        }
        return control * 10 > length;
    }

    /** Cuts a trailing, incomplete UTF-8 sequence so a page boundary does not produce a broken character. */
    static int trimIncompleteUtf8(byte[] bytes, int length) {
        int i = length;
        int back = 0;
        while (i > 0 && back < 3 && (bytes[i - 1] & 0xC0) == 0x80) {
            i--;
            back++;
        }
        if (i > 0) {
            int lead = bytes[i - 1] & 0xFF;
            int needed = lead >= 0xF0 ? 4 : lead >= 0xE0 ? 3 : lead >= 0xC0 ? 2 : 1;
            if (needed > 1 && length - (i - 1) < needed) {
                return i - 1;
            }
        }
        return length;
    }
}
