package dash.cmd;

import java.util.Locale;

/** Small formatting helpers of the in-game interface (durations, ages, bars, text clipping). Pure functions. */
public final class Fmt {
    private Fmt() {
    }

    /** "3d 4h", "2h 5m", "7m", "40s": the two largest non-zero units of a duration. */
    public static String duration(long millis) {
        long s = Math.max(0L, millis / 1000L);
        long d = s / 86_400L;
        long h = (s % 86_400L) / 3_600L;
        long m = (s % 3_600L) / 60L;
        if (d > 0) {
            return d + "d" + (h > 0 ? " " + h + "h" : "");
        }
        if (h > 0) {
            return h + "h" + (m > 0 ? " " + m + "m" : "");
        }
        if (m > 0) {
            return m + "m";
        }
        return s + "s";
    }

    /** "just now", "5m ago", "3h ago", "2d ago"; "-" for a missing time. */
    public static String ago(long thenMillis, long nowMillis) {
        if (thenMillis <= 0) {
            return "-";
        }
        long diff = Math.max(0L, nowMillis - thenMillis);
        if (diff < 45_000L) {
            return "just now";
        }
        return duration(diff).split(" ")[0] + " ago";
    }

    /** Like {@link #ago(long, long)} in the language of {@code tr}. */
    public static String ago(long thenMillis, long nowMillis, Tr tr) {
        if (thenMillis <= 0) {
            return "-";
        }
        long diff = Math.max(0L, nowMillis - thenMillis);
        if (diff < 45_000L) {
            return tr.t("just now");
        }
        return tr.t("{0} ago", duration(diff).split(" ")[0]);
    }

    /** Bytes as "900 B", "12 KB", "512 MB" or "3.4 GB". */
    public static String bytes(long bytes) {
        double b = Math.max(0, bytes);
        if (b < 1024) {
            return String.format(Locale.ROOT, "%.0f B", b);
        }
        if (b < 1024.0 * 1024.0) {
            return String.format(Locale.ROOT, "%.0f KB", b / 1024.0);
        }
        double mb = b / (1024.0 * 1024.0);
        if (mb >= 1024) {
            return String.format(Locale.ROOT, "%.1f GB", mb / 1024.0);
        }
        return String.format(Locale.ROOT, "%.0f MB", mb);
    }

    public static String oneDecimal(double value) {
        return Double.isNaN(value) || Double.isInfinite(value) ? "-" : String.format(Locale.ROOT, "%.1f", value);
    }

    /** At most {@code max} characters; a longer text ends with an ellipsis. Control characters become spaces. */
    public static String clip(String text, int max) {
        if (text == null) {
            return "";
        }
        StringBuilder flat = new StringBuilder(Math.min(text.length(), max + 1));
        boolean space = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            boolean blank = Character.isISOControl(c) || Character.isWhitespace(c);
            if (blank) {
                if (!space && flat.length() > 0) {
                    flat.append(' ');
                }
                space = true;
            } else {
                flat.append(c);
                space = false;
            }
        }
        String out = flat.toString().trim();
        return out.length() <= max ? out : out.substring(0, Math.max(0, max - 3)).trim() + "...";
    }

    /** A meter of {@code width} cells: the filled part first ({@code fraction} 0..1), as a block string. */
    public static String filled(double fraction, int width) {
        int on = (int) Math.round(Math.max(0.0, Math.min(1.0, Double.isNaN(fraction) ? 0 : fraction)) * width);
        return "█".repeat(on);
    }

    public static String empty(double fraction, int width) {
        int on = (int) Math.round(Math.max(0.0, Math.min(1.0, Double.isNaN(fraction) ? 0 : fraction)) * width);
        return "░".repeat(Math.max(0, width - on));
    }

    /** The first characters of a ticket or record id (the number the panel shows with a leading "#"). */
    public static String shortId(String id) {
        if (id == null) {
            return "";
        }
        return id.substring(0, Math.min(8, id.length()));
    }
}
