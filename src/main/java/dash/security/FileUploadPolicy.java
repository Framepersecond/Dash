package dash.security;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Decides which files the web file manager may create (upload, rename target, new editor file). The file manager
 * works on the whole server folder, so without a policy a "files.write" account could drop a start script or a
 * plugin jar and get code execution at the next restart. Plugin jars have their own, validated upload path.
 */
public final class FileUploadPolicy {
    private static final Set<String> SCRIPT_OR_BINARY = Set.of(
            ".bat", ".cmd", ".sh", ".ps1", ".exe", ".dll", ".so", ".dylib", ".com", ".vbs", ".msi", ".scr", ".bash");

    private FileUploadPolicy() {
    }

    /** Lower-case name without the trailing dots and spaces that Windows silently drops. */
    public static String bareName(String name) {
        String lower = name == null ? "" : name.toLowerCase(Locale.ROOT);
        int end = lower.length();
        while (end > 0 && (lower.charAt(end - 1) == '.' || lower.charAt(end - 1) == ' ')) {
            end--;
        }
        return lower.substring(0, end);
    }

    public static boolean isScriptOrBinary(String name) {
        String bare = bareName(name);
        for (String ext : SCRIPT_OR_BINARY) {
            if (bare.endsWith(ext)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Null when the file may be created at {@code canonicalTarget}, otherwise the reason.
     *
     * @param jarFreeFolders folders (relative to the server root, "/" separated) that must not receive jar files
     *                       through the file manager, for example "plugins" and "plugins/update"
     */
    public static String blockedReason(Path canonicalRoot, Path canonicalTarget, String fileName,
            List<String> jarFreeFolders) {
        if (fileName == null || fileName.isBlank()) {
            return "Missing file name.";
        }
        if (fileName.endsWith(".") || fileName.endsWith(" ")) {
            return "File names must not end with a dot or a space.";
        }
        if (isScriptOrBinary(fileName)) {
            return "Scripts and executables cannot be created through the file manager.";
        }
        if (bareName(fileName).endsWith(".jar") && canonicalRoot != null && canonicalTarget != null) {
            Path parent = canonicalTarget.getParent();
            if (parent != null && parent.startsWith(canonicalRoot)) {
                String relative = canonicalRoot.relativize(parent).toString().replace('\\', '/').toLowerCase(Locale.ROOT);
                for (String folder : jarFreeFolders) {
                    if (relative.equals(folder.toLowerCase(Locale.ROOT))) {
                        return dash.web.Words.pick("Plugin jars must be installed with the plugin upload, which validates them.", "Mod jars must be installed with the mod upload, which validates them.");
                    }
                }
            }
        }
        return null;
    }
}
