package dash.offsite;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;

/** A local or network (NAS) folder. Also the target the tests use. Writes go through a temp file and an atomic move. */
public final class FolderTarget implements OffsiteTarget {
    private final Path folder;

    public FolderTarget(Path folder) {
        this.folder = folder.toAbsolutePath().normalize();
    }

    @Override
    public String describe() {
        return "Folder " + folder;
    }

    private Path object(String name) throws IOException {
        if (!NAME.matcher(name).matches()) {
            throw new TargetException("Not a backup object name.", false);
        }
        return folder.resolve(name);
    }

    @Override
    public void put(String name, Path file, Throttle throttle) throws IOException {
        Path target = object(name);
        try {
            Files.createDirectories(folder);
        } catch (IOException ex) {
            throw new TargetException("The folder cannot be created or written: " + ex.getMessage(), true, ex);
        }
        Path part = folder.resolve(name + ".part");
        try (InputStream in = Throttle.wrap(Files.newInputStream(file), throttle);
                OutputStream out = Files.newOutputStream(part, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
            in.transferTo(out);
        } catch (IOException ex) {
            Files.deleteIfExists(part);
            throw new TargetException("Writing to the folder failed: " + ex.getMessage(), true, ex);
        }
        try {
            Files.move(part, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (java.nio.file.AtomicMoveNotSupportedException ex) {
            Files.move(part, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    @Override
    public void get(String name, Path dest, long maxBytes, Throttle throttle) throws IOException {
        Path source = object(name);
        if (!Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS)) {
            throw new TargetException("The object does not exist.", false);
        }
        if (Files.size(source) > maxBytes) {
            throw new TargetException("The object is larger than the allowed " + maxBytes + " bytes.", false);
        }
        try (InputStream in = Throttle.wrap(Files.newInputStream(source), throttle);
                OutputStream out = Files.newOutputStream(dest, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
            in.transferTo(out);
        }
    }

    @Override
    public List<Obj> list() throws IOException {
        List<Obj> out = new ArrayList<>();
        if (!Files.isDirectory(folder)) {
            return out;
        }
        try (var stream = Files.list(folder)) {
            for (Path p : stream.toList()) {
                String name = p.getFileName().toString();
                if (NAME.matcher(name).matches() && Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) {
                    out.add(new Obj(name, Files.size(p), Files.getLastModifiedTime(p).toMillis()));
                }
            }
        }
        return out;
    }

    @Override
    public void delete(String name) throws IOException {
        Files.deleteIfExists(object(name));
    }
}
