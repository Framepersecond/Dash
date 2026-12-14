package dash;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;

import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.regex.Pattern;

public class ConsoleLogAppender extends AbstractAppender {

    private static final int MAX_LOGS = 1000;
    private static final int MAX_LINE = 4000;
    private static final Pattern ANSI = Pattern.compile("\u001B\\[[;\\d]*[ -/]*[@-~]");
    private static final LinkedList<Entry> logBuffer = new LinkedList<>();
    private static long sequence;
    private static final java.util.concurrent.ConcurrentHashMap<String, Long> warningCooldown = new java.util.concurrent.ConcurrentHashMap<>();
    private static final long WARNING_WEBHOOK_COOLDOWN_MS = 5000L;

    /** One console line: {@code message} is the raw text, {@code display} adds the plugin prefix. */
    public record Entry(long seq, long time, String level, String message, String display) {
    }

    public ConsoleLogAppender() {
        super("DashWebConsole", null, null, false, Property.EMPTY_ARRAY);
    }

    @Override
    public void append(LogEvent event) {
        String message = event.getMessage().getFormattedMessage();
        String clean = message == null ? "" : ANSI.matcher(message).replaceAll("");
        String display = clean;
        String logger = event.getLoggerName();
        if (logger != null && !logger.isBlank() && logger.indexOf('.') < 0 && !"Minecraft".equals(logger)
                && !clean.startsWith("[")) {
            display = "[" + logger + "] " + clean;
        }
        add(event.getTimeMillis(), event.getLevel().name(), clean, display);

        // Mirror WARN/ERROR lines to Discord if configured, with lightweight de-dup cooldown.
        if (event.getLevel().isMoreSpecificThan(org.apache.logging.log4j.Level.WARN) && message != null
                && !message.isBlank()) {
            String normalized = message.trim();
            long now = System.currentTimeMillis();
            Long last = warningCooldown.get(normalized);
            if (last == null || (now - last) > WARNING_WEBHOOK_COOLDOWN_MS) {
                warningCooldown.put(normalized, now);
                DiscordWebhookManager manager = Dash.getDiscordWebhookManager();
                if (manager != null) {
                    manager.dispatch(DiscordWebhookManager.EVENT_CONSOLE_WARNINGS,
                            "[" + event.getLevel().name() + "] " + normalized);
                }
            }
        }
    }

    private static void add(long time, String level, String message, String display) {
        if (message != null && message.length() > MAX_LINE) {
            message = message.substring(0, MAX_LINE) + "... (truncated)";
        }
        if (display != null && display.length() > MAX_LINE + 64) {
            display = display.substring(0, MAX_LINE + 64) + "... (truncated)";
        }
        synchronized (logBuffer) {
            logBuffer.add(new Entry(++sequence, time, level, message, display));
            if (logBuffer.size() > MAX_LOGS) {
                logBuffer.removeFirst();
            }
        }
    }

    /** Records a command sent from the panel so the console shows it the way the operator typed it. */
    public static void recordCommand(String command) {
        if (command == null || command.isBlank()) {
            return;
        }
        String clean = ANSI.matcher(dash.security.ConsoleCommandPolicy.maskForLog(command)).replaceAll("");
        String text = "> " + clean.replaceAll("[\\p{Cntrl}&&[^\\t]]", " ").trim();
        add(System.currentTimeMillis(), "CMD", text, text);
    }

    public static List<String> getLogs() {
        synchronized (logBuffer) {
            List<String> lines = new ArrayList<>(logBuffer.size());
            for (Entry entry : logBuffer) {
                if (!"CMD".equals(entry.level())) {
                    lines.add(entry.message());
                }
            }
            return lines;
        }
    }

    /** Entries newer than {@code afterSeq} (0 = everything buffered). */
    public static List<Entry> getEntries(long afterSeq) {
        synchronized (logBuffer) {
            List<Entry> out = new ArrayList<>();
            for (Entry entry : logBuffer) {
                if (entry.seq() > afterSeq) {
                    out.add(entry);
                }
            }
            return out;
        }
    }

    public static void register() {
        Logger rootLogger = (Logger) LogManager.getRootLogger();
        ConsoleLogAppender appender = new ConsoleLogAppender();
        appender.start();
        rootLogger.addAppender(appender);
    }
}
