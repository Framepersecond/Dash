package dash.restart;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The text interface of the restart module: {@code /dash restart [schedule ...|cancel|now [seconds]]}. Platform free;
 * the Paper command only checks who may call it (console and operators) and prints the lines.
 */
public final class RestartConsole {
    public static final String USAGE = "Usage: /dash restart | schedule [daily <times> [days] | once <yyyy-MM-dd HH:mm> | remove <id> | clear | skip | unskip | enable | disable] | cancel | now [seconds]";
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss z", Locale.ROOT);

    private RestartConsole() {
    }

    /** {@code args} are the words after {@code restart}. */
    public static List<String> run(RestartEngine engine, String actor, String[] args) {
        List<String> out = new ArrayList<>();
        if (engine == null) {
            out.add("The restart module is not running.");
            return out;
        }
        String sub = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "status";
        switch (sub) {
            case "status" -> status(engine, out);
            case "cancel" -> out.add(engine.cancel(actor).message());
            case "now" -> now(engine, actor, args, out);
            case "schedule" -> schedule(engine, actor, args, out);
            default -> out.add(USAGE);
        }
        return out;
    }

    private static void now(RestartEngine engine, String actor, String[] args, List<String> out) {
        long seconds;
        if (args.length > 1) {
            try {
                seconds = Long.parseLong(args[1].trim());
            } catch (NumberFormatException ex) {
                out.add("Seconds must be a whole number (0 restarts at once).");
                return;
            }
        } else {
            seconds = engine.settings().nowSeconds();
        }
        if (seconds < 0 || seconds > 86_400) {
            out.add("Seconds must be between 0 and 86400.");
            return;
        }
        out.add(engine.startNow(actor, seconds, "console command").message());
    }

    private static void schedule(RestartEngine engine, String actor, String[] args, List<String> out) {
        String action = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
        switch (action) {
            case "" -> status(engine, out);
            case "daily" -> {
                if (args.length < 3) {
                    out.add("Usage: /dash restart schedule daily <times like 04:00,16:00> [days like mon,wed or weekdays]");
                } else {
                    out.add(engine.addDaily(args[2], args.length > 3 ? args[3] : "", "", actor).message());
                }
            }
            case "once" -> {
                if (args.length < 4) {
                    out.add("Usage: /dash restart schedule once <yyyy-MM-dd> <HH:mm>");
                } else {
                    out.add(engine.addOnce(args[2] + " " + args[3], "", actor).message());
                }
            }
            case "remove" -> out.add(args.length < 3 ? "Usage: /dash restart schedule remove <id>" : engine.removeSchedule(args[2], actor).message());
            case "clear" -> out.add(engine.clearSchedules(actor).message());
            case "skip" -> out.add(engine.skipNext(actor).message());
            case "unskip" -> out.add(engine.unskip(actor).message());
            case "enable" -> out.add(engine.setEnabled(true, actor).message());
            case "disable" -> out.add(engine.setEnabled(false, actor).message());
            default -> out.add(USAGE);
        }
    }

    private static void status(RestartEngine engine, List<String> out) {
        RestartEngine.Status s = engine.status();
        out.add("Scheduled restarts are " + (s.enabled() ? "ON" : "OFF") + " (time zone " + s.zone() + ").");
        switch (s.phase()) {
            case COUNTDOWN -> out.add("Countdown running: " + Countdown.words(s.remainingSeconds()) + " left (" + (s.source() == RestartEngine.Source.MANUAL
                    ? "started by " + s.actor() : "scheduled") + (s.forced() ? ", forced after waiting" : "") + ").");
            case WAITING_QUIET -> out.add("Waiting for a quiet moment: " + s.players() + " players online, waited " + s.waitedMillis() / 1000 + " s.");
            default -> {
                if (s.nextMillis() > 0) {
                    out.add("Next restart: " + format(s.nextMillis(), s.zone()) + " (" + s.nextLabel() + ")" + (s.nextSkipped() ? ", one skipped" : "") + ".");
                } else {
                    out.add("No restart is planned.");
                }
            }
        }
        for (RestartSchedule.Entry e : s.schedules()) {
            out.add("  [" + e.id() + "] " + RestartSchedule.describe(e) + (e.enabled() ? "" : " (off)"));
        }
    }

    public static String format(long millis, ZoneId zone) {
        return STAMP.format(Instant.ofEpochMilli(millis).atZone(zone));
    }
}
