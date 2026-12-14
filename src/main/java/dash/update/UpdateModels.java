package dash.update;

import java.nio.file.Path;
import java.util.List;

/** Plain data of the update manager. Platform free. */
public final class UpdateModels {
    private UpdateModels() {
    }

    /** A plugin the platform reports as installed. {@code jar} and {@code dataFolder} may be null when unknown. */
    public record InstalledPlugin(String name, String version, Path jar, Path dataFolder, boolean enabled) {
        public InstalledPlugin {
            name = name == null ? "" : name;
            version = version == null ? "" : version;
        }
    }

    public enum Source { MODRINTH, GITHUB }

    /** A version published by a source (a Modrinth version or a GitHub release asset). */
    public record RemoteVersion(Source source, String projectId, String versionId, String versionNumber, String versionType,
            String published, String changelog, List<String> gameVersions, List<String> loaders, String fileName,
            String downloadUrl, String sha512, String sha256, long size) {
        public RemoteVersion {
            gameVersions = gameVersions == null ? List.of() : List.copyOf(gameVersions);
            loaders = loaders == null ? List.of() : List.copyOf(loaders);
            changelog = changelog == null ? "" : changelog;
            versionType = versionType == null || versionType.isBlank() ? "release" : versionType;
        }
    }

    public enum Status { UP_TO_DATE, UPDATE, UNKNOWN, SELF, ERROR }

    /**
     * One line of the discovery table. {@code latest} is set for UPDATE (and for UP_TO_DATE when the source has no newer
     * version, for the changelog of the current one it is null).
     */
    public record Row(InstalledPlugin plugin, String jarName, String installedSha512, Status status, String currentVersion,
            RemoteVersion latest, String note, boolean compatible, boolean patchUpdate, boolean denied) {
    }

    /** Outcome of discovery, with the time it was made. */
    public record Discovery(long checkedAt, List<Row> rows, String error) {
        public Discovery {
            rows = rows == null ? List.of() : List.copyOf(rows);
            error = error == null ? "" : error;
        }
    }

    /** What the platform's lab returns: the raw console lines of the isolated boot. */
    public record LabRun(boolean reachedReady, boolean timedOut, boolean launched, long durationMillis, List<String> lines,
            String note) {
        public LabRun {
            lines = lines == null ? List.of() : List.copyOf(lines);
            note = note == null ? "" : note;
        }
    }

    /** One console line as the watch sees it. */
    public record ConsoleLine(long seq, String level, String text) {
    }

    /** A batch of console lines and the sequence number to ask for the next batch. */
    public record ConsoleTail(List<ConsoleLine> lines, long lastSeq) {
    }
}
