package dash.update;

import dash.update.UpdateModels.ConsoleLine;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads console output (the isolated lab's stdout or the live console tail) and decides what it says about one plugin:
 * did it enable, did it fail to load or enable, was it disabled, did it log errors or exceptions. A line belongs to the
 * plugin when it names the plugin, its jar file or (for stack frames) the package of its main class; a record that does
 * not start with a time stamp continues the record before it, so a stack trace is attributed as a whole. The same
 * analysis serves the trial and the post-rollout watch. Platform free.
 */
public final class LogAnalyzer {
    private static final Pattern STAMP = Pattern.compile("^\\[\\d{1,2}:\\d{2}:\\d{2}(?:\\.\\d+)?\\s+([A-Za-z]+)(?:\\]|/)");
    private static final Pattern STAMP_START = Pattern.compile("^\\[\\d{1,2}:\\d{2}:\\d{2}");
    private static final Pattern THROWABLE = Pattern.compile("\\b[\\w.$]+(?:Exception|Error)\\b(?::|$|\\s)");
    private static final Pattern FRAME = Pattern.compile("^\\s*(?:at\\s|Caused by|\\.\\.\\. \\d+ more|Suppressed:)");
    private static final Pattern DONE = Pattern.compile("(?i)\\bDone \\(.*\\)! For help");

    private LogAnalyzer() {
    }

    /** Which plugin to look for. {@code jarName} may be empty, {@code mainPackage} too. */
    public record PluginRef(String name, String jarName, String mainPackage) {
        public PluginRef {
            name = name == null ? "" : name;
            jarName = jarName == null ? "" : jarName;
            mainPackage = mainPackage == null ? "" : mainPackage;
        }
    }

    public enum Kind { ENABLED, ENABLE_FAILED, LOAD_FAILED, DISABLED, EXCEPTION, ERROR }

    public record Finding(Kind kind, String line) {
        public boolean failure() {
            return kind != Kind.ENABLED;
        }
    }

    /**
     * @param enabled      an "Enabling &lt;name&gt;" line was seen
     * @param findings     every classified line, in order
     * @param warnings     attributed warning records (never a failure)
     * @param errorRecords attributed records that are failures (errors and exceptions)
     */
    public record Report(boolean enabled, List<Finding> findings, int warnings, int errorRecords) {
        public List<Finding> failures() {
            List<Finding> out = new ArrayList<>();
            for (Finding f : findings) {
                if (f.failure()) {
                    out.add(f);
                }
            }
            return out;
        }

        public boolean clean() {
            return failures().isEmpty();
        }
    }

    /** A console line with level, from raw server output ({@code [12:00:01 ERROR]: ...}). Level is "" when unknown. */
    public static ConsoleLine fromRaw(long seq, String raw) {
        Matcher m = STAMP.matcher(raw);
        String level = m.find() ? m.group(1).toUpperCase(Locale.ROOT) : "";
        return new ConsoleLine(seq, level, raw);
    }

    public static List<ConsoleLine> fromRaw(List<String> raw) {
        List<ConsoleLine> out = new ArrayList<>(raw.size());
        long seq = 0;
        for (String line : raw) {
            out.add(fromRaw(++seq, line));
        }
        return out;
    }

    /** Index of the line that says the server finished starting ("Done (3.2s)! For help"), or -1. */
    public static int readyIndex(List<ConsoleLine> lines) {
        for (int i = 0; i < lines.size(); i++) {
            if (DONE.matcher(lines.get(i).text()).find()) {
                return i;
            }
        }
        return -1;
    }

    /**
     * @param disabledIsFailure lines before this index count a "Disabling &lt;name&gt;" as a failure (the plugin switched
     *                          itself off while the server was starting); at or after it they are ignored (a normal stop
     *                          disables everything). Pass {@code Integer.MAX_VALUE} to always fail, 0 to never.
     */
    public static Report analyze(List<ConsoleLine> lines, PluginRef plugin, int disabledIsFailure) {
        List<Finding> findings = new ArrayList<>();
        boolean enabled = false;
        int warnings = 0;
        int errors = 0;
        Pattern name = plugin.name().length() >= 3
                ? Pattern.compile("(?<![A-Za-z0-9_])" + Pattern.quote(plugin.name()) + "(?![A-Za-z0-9_])") : null;
        String bracket = "[" + plugin.name() + "]";
        String jar = plugin.jarName().toLowerCase(Locale.ROOT);
        String pkg = plugin.mainPackage().isEmpty() ? "" : plugin.mainPackage() + ".";
        boolean attributed = false;
        boolean recordCounted = false;
        String recordLevel = "";
        for (int i = 0; i < lines.size(); i++) {
            ConsoleLine cl = lines.get(i);
            String text = cl.text();
            boolean newRecord = STAMP_START.matcher(text).find() || (!cl.level().isEmpty() && !FRAME.matcher(text).find()
                    && !text.startsWith("\t") && !text.startsWith(" "));
            if (newRecord) {
                recordLevel = cl.level().isEmpty() ? levelOf(text) : cl.level();
                boolean mentions = (name != null && name.matcher(text).find()) || text.contains(bracket)
                        || (!jar.isEmpty() && text.toLowerCase(Locale.ROOT).contains(jar));
                attributed = mentions;
                recordCounted = false;
            } else {
                boolean frame = !pkg.isEmpty() && text.contains(pkg);
                if (frame && !attributed) {
                    // A stack frame of this plugin inside a record that did not name it (another plugin's error handler).
                    attributed = true;
                    boolean serious = recordLevel.equals("ERROR") || recordLevel.equals("FATAL") || recordLevel.equals("SEVERE") || recordLevel.startsWith("WARN");
                    if (serious) {
                        findings.add(new Finding(Kind.EXCEPTION, text));
                        errors++;
                        recordCounted = true;
                        continue;
                    }
                    recordCounted = false;
                }
            }
            if (!attributed) {
                continue;
            }
            String lower = text.toLowerCase(Locale.ROOT);
            if (lower.contains("could not load '") && !jar.isEmpty() && lower.contains(jar)) {
                findings.add(new Finding(Kind.LOAD_FAILED, text));
                errors++;
                recordCounted = true;
                continue;
            }
            if (lower.contains("error occurred while enabling")) {
                findings.add(new Finding(Kind.ENABLE_FAILED, text));
                errors++;
                recordCounted = true;
                continue;
            }
            if (newRecord && lower.contains("enabling ") && name != null && name.matcher(text).find()) {
                enabled = true;
                findings.add(new Finding(Kind.ENABLED, text));
                continue;
            }
            if (newRecord && lower.contains("disabling ") && name != null && name.matcher(text).find()) {
                if (i < disabledIsFailure) {
                    findings.add(new Finding(Kind.DISABLED, text));
                    errors++;
                    recordCounted = true;
                }
                continue;
            }
            boolean severe = recordLevel.equals("ERROR") || recordLevel.equals("FATAL") || recordLevel.equals("SEVERE");
            boolean throwable = THROWABLE.matcher(text).find() && !FRAME.matcher(text).find() || text.startsWith("Caused by");
            if (severe && newRecord && !recordCounted) {
                findings.add(new Finding(throwable ? Kind.EXCEPTION : Kind.ERROR, text));
                errors++;
                recordCounted = true;
            } else if (!newRecord && severe && !recordCounted && throwable) {
                findings.add(new Finding(Kind.EXCEPTION, text));
                errors++;
                recordCounted = true;
            } else if (!severe && throwable && !recordCounted && !recordLevel.equals("INFO") && !recordLevel.isEmpty()) {
                findings.add(new Finding(Kind.EXCEPTION, text));
                errors++;
                recordCounted = true;
            } else if (newRecord && recordLevel.startsWith("WARN") && !recordCounted) {
                warnings++;
                recordCounted = true;
            }
        }
        return new Report(enabled, findings, warnings, errors);
    }

    private static String levelOf(String text) {
        Matcher m = STAMP.matcher(text);
        return m.find() ? m.group(1).toUpperCase(Locale.ROOT) : "";
    }

    /** Short evidence lines for the report: the failures first, then the enable line; at most {@code max}. */
    public static List<String> evidence(Report report, int max) {
        List<String> out = new ArrayList<>();
        for (Finding f : report.findings()) {
            if (f.failure() && out.size() < max) {
                out.add(shorten(f.line()));
            }
        }
        for (Finding f : report.findings()) {
            if (!f.failure() && out.size() < max) {
                out.add(shorten(f.line()));
                break;
            }
        }
        return out;
    }

    static String shorten(String line) {
        String clean = line.replaceAll("[\\p{Cntrl}&&[^\\t]]", " ").trim();
        return clean.length() > 300 ? clean.substring(0, 300) + "..." : clean;
    }
}
