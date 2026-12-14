package dash.gdpr;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The person a data-protection request is about: a Minecraft account, known by uuid, name or both. Providers match on
 * whichever identifiers their store uses. Platform free.
 */
public record Subject(String uuid, String name) {
    private static final Pattern UUID_TEXT = Pattern.compile("[0-9a-fA-F]{8}-?[0-9a-fA-F]{4}-?[0-9a-fA-F]{4}-?[0-9a-fA-F]{4}-?[0-9a-fA-F]{12}");
    private static final Pattern NAME_TEXT = Pattern.compile("\\.?[A-Za-z0-9_]{1,16}");

    public Subject {
        uuid = canonicalUuid(uuid);
        name = name == null ? "" : name.strip();
    }

    public boolean hasUuid() {
        return !uuid.isEmpty();
    }

    public boolean hasName() {
        return !name.isEmpty();
    }

    /** What the administrator typed or the best identifier we have. */
    public String display() {
        return hasName() ? name : uuid;
    }

    /** Lower case name, empty when unknown. */
    public String lowerName() {
        return name.toLowerCase(Locale.ROOT);
    }

    public static boolean looksLikeUuid(String text) {
        return text != null && UUID_TEXT.matcher(text.strip()).matches();
    }

    public static boolean looksLikeName(String text) {
        return text != null && NAME_TEXT.matcher(text.strip()).matches();
    }

    /** Lower case with hyphens (8-4-4-4-12), or an empty text when {@code text} is not a uuid. */
    public static String canonicalUuid(String text) {
        if (text == null || !looksLikeUuid(text)) {
            return "";
        }
        String hex = text.strip().replace("-", "").toLowerCase(Locale.ROOT);
        return hex.substring(0, 8) + "-" + hex.substring(8, 12) + "-" + hex.substring(12, 16) + "-" + hex.substring(16, 20) + "-" + hex.substring(20);
    }

    /** Parses what an administrator typed: a uuid, or a Minecraft name. Null for anything else. */
    public static Subject parse(String input) {
        String text = input == null ? "" : input.strip();
        if (looksLikeUuid(text)) {
            return new Subject(text, "");
        }
        if (looksLikeName(text)) {
            return new Subject("", text);
        }
        return null;
    }

    /** The same person with both identifiers filled in. */
    public Subject with(String newUuid, String newName) {
        return new Subject(hasUuid() ? uuid : newUuid, hasName() ? name : newName);
    }
}
