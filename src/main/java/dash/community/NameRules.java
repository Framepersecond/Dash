package dash.community;

import java.util.Locale;
import java.util.regex.Pattern;

/** Minecraft name and UUID rules and text cleaning for public input. Platform free. */
public final class NameRules {
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]{3,16}");
    private static final Pattern UUID_DASHED = Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final Pattern UUID_PLAIN = Pattern.compile("[0-9a-fA-F]{32}");
    /** Discord: new usernames (2-32 letters, digits, dot, underscore, dash) or the old Name#1234 form. */
    private static final Pattern DISCORD = Pattern.compile("@?[A-Za-z0-9_.\\-]{2,32}(#[0-9]{4})?");

    private NameRules() {
    }

    /** True for a valid Java Edition account name (3-16 letters, digits, underscore). */
    public static boolean validName(String name) {
        return name != null && NAME.matcher(name).matches();
    }

    /** The name trimmed, or null when it is not valid. */
    public static String cleanName(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return validName(trimmed) ? trimmed : null;
    }

    /** Lower-case key for comparing names (Minecraft names are case-insensitive). */
    public static String key(String name) {
        return name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
    }

    /** A UUID in the dashed lower-case form, or null. */
    public static String normalizeUuid(String raw) {
        if (raw == null) {
            return null;
        }
        String t = raw.trim();
        if (UUID_PLAIN.matcher(t).matches()) {
            t = t.substring(0, 8) + "-" + t.substring(8, 12) + "-" + t.substring(12, 16) + "-" + t.substring(16, 20) + "-" + t.substring(20);
        }
        return UUID_DASHED.matcher(t).matches() ? t.toLowerCase(Locale.ROOT) : null;
    }

    /** A Discord tag as typed, or null when blank or implausible. */
    public static String cleanDiscord(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String t = raw.trim();
        return DISCORD.matcher(t).matches() ? t : null;
    }

    /**
     * Free text from a visitor: control characters (except line breaks and tabs) and bidirectional overrides removed, line
     * breaks normalised, trimmed and cut to {@code max} characters. Never returns null. Escaping for output is a separate
     * step at every place the text is shown.
     */
    public static String text(String raw, int max) {
        if (raw == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(Math.min(raw.length(), max));
        for (int i = 0; i < raw.length() && out.length() < max; i++) {
            char c = raw.charAt(i);
            if (c == '\r') {
                continue;
            }
            if (c == '\n' || c == '\t') {
                out.append(c);
            } else if (Character.isISOControl(c) || (c >= 0x202A && c <= 0x202E) || (c >= 0x2066 && c <= 0x2069)
                    || c == 0x2028 || c == 0x2029 || c == 0xFEFF) {
                continue;
            } else {
                out.append(c);
            }
        }
        return out.toString().trim();
    }

    /**
     * Text of a few lines (for in-game messages and kick screens): every line cleaned like {@link #line}, empty lines in the
     * middle kept once, at most {@code maxLines} lines and {@code max} characters in total. Never returns null.
     */
    public static String lines(String raw, int max, int maxLines) {
        String[] parts = text(raw, max * 2).split("\n", -1);
        StringBuilder out = new StringBuilder();
        int n = 0;
        boolean blank = false;
        for (String part : parts) {
            String l = part.replace('\t', ' ').replaceAll(" {2,}", " ").trim();
            if (l.isEmpty()) {
                blank = out.length() > 0;
                continue;
            }
            if (n >= Math.max(1, maxLines)) {
                break;
            }
            if (out.length() > 0) {
                out.append(blank && n + 1 < maxLines ? "\n\n" : "\n");
                n += blank && n + 1 < maxLines ? 1 : 0;
            }
            blank = false;
            out.append(l);
            n++;
        }
        String s = out.toString();
        return s.length() <= max ? s : s.substring(0, max).trim();
    }

    /** One line of text (line breaks and tabs become spaces, repeated spaces collapse). */
    public static String line(String raw, int max) {
        String flat = text(raw, max * 2).replace('\n', ' ').replace('\t', ' ').replaceAll(" {2,}", " ").trim();
        return flat.length() <= max ? flat : flat.substring(0, max).trim();
    }
}
