package dash.qol;

import dash.security.ConsoleCommandPolicy;
import dash.security.InputRules;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Input rules shared by the quality-of-life modules. Platform free, no state. */
public final class QolRules {
    /** Most players one bulk request may name. */
    public static final int MAX_BULK_PLAYERS = 100;
    public static final int MAX_REASON = 200;
    public static final int MAX_MESSAGE = 256;
    public static final int MAX_ANNOUNCEMENT = 256;

    private QolRules() {
    }

    /** Null when {@code text} is a usable chat line of at most {@code max} characters, else a short reason. */
    public static String textProblem(String text, int max, boolean required) {
        if (text == null || text.isBlank()) {
            return required ? "The text is empty." : null;
        }
        if (text.length() > max) {
            return "The text is too long (limit " + max + " characters).";
        }
        if (InputRules.hasControlChars(text) || text.indexOf('§') >= 0) {
            return "The text contains control characters.";
        }
        return null;
    }

    /** "" or a server id of digits (NeoDash); anything else is refused. */
    public static boolean validScope(String scope) {
        return scope != null && (scope.isEmpty() || scope.matches("[0-9]{1,18}"));
    }

    /**
     * True when the command, or a command it wraps ({@code execute ... run login x}), carries a password: such commands
     * are never stored in a history or a favourite list.
     */
    public static boolean isSecretCommand(String command) {
        if (command == null) {
            return false;
        }
        for (String candidate : ConsoleCommandPolicy.commandCandidates(command)) {
            String trimmed = candidate.trim();
            if (!ConsoleCommandPolicy.maskForLog(trimmed).equals(trimmed)) {
                return true;
            }
        }
        return false;
    }

    /** The command as it is stored: trimmed, without leading slashes; null when it may not be stored at all. */
    public static String storableCommand(String command) {
        if (command == null) {
            return null;
        }
        String text = command.trim();
        while (text.startsWith("/")) {
            text = text.substring(1).trim();
        }
        if (text.isEmpty() || ConsoleCommandPolicy.problem(text) != null || isSecretCommand(text)) {
            return null;
        }
        return text;
    }

    /**
     * Player names from a list separated by commas, spaces or new lines, without duplicates (case-insensitive, first
     * spelling wins). Invalid names are returned in {@code invalid}.
     */
    public static List<String> parsePlayers(String raw, List<String> invalid) {
        Map<String, String> unique = new LinkedHashMap<>();
        if (raw != null) {
            for (String part : raw.split("[,;\\s]+")) {
                String name = part.trim();
                if (name.isEmpty()) {
                    continue;
                }
                if (!InputRules.isPlayerName(name)) {
                    if (invalid != null && invalid.size() < 20) {
                        invalid.add(name.length() > 40 ? name.substring(0, 40) : name);
                    }
                    continue;
                }
                unique.putIfAbsent(name.toLowerCase(Locale.ROOT), name);
            }
        }
        return new ArrayList<>(unique.values());
    }

    /** A JSON string literal (quotes included) for {@code tellraw}; only for text that passed {@link #textProblem}. */
    public static String jsonString(String text) {
        String value = text == null ? "" : text;
        StringBuilder out = new StringBuilder(value.length() + 8).append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                default -> {
                    if (c < 0x20 || c == 0x7f || c == ' ' || c == ' ') {
                        out.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"').toString();
    }

    /** {@code tellraw <target> {"text":"..."}} for a console-only platform; the target is a player name or {@code @a}. */
    public static String tellraw(String target, String text) {
        return "tellraw " + target + " {\"text\":" + jsonString(text) + "}";
    }

    /** One line for an audit entry: control characters and long tails removed. */
    public static String auditText(String text, int max) {
        String value = text == null ? "" : text;
        StringBuilder out = new StringBuilder(Math.min(value.length(), max));
        for (int i = 0; i < value.length() && out.length() < max; i++) {
            char c = value.charAt(i);
            out.append(Character.isISOControl(c) ? ' ' : c);
        }
        return out.toString();
    }
}
