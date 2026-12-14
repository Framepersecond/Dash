package dash.maintenance;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** {@code /dash maintenance on [minutes] | off | status} as lines of text (platform free; the command checks who may call it). */
public final class MaintenanceConsole {
    public static final String USAGE = "Usage: /dash maintenance on [minutes until it ends by itself] | off | status";
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC);

    private MaintenanceConsole() {
    }

    public static List<String> run(MaintenanceEngine engine, String actor, String[] args) {
        List<String> out = new ArrayList<>();
        if (engine == null) {
            out.add("The maintenance module is not running.");
            return out;
        }
        String sub = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "status";
        switch (sub) {
            case "status" -> status(engine, out);
            case "off" -> out.add(engine.off(actor).message());
            case "on" -> {
                Integer minutes = null;
                if (args.length > 1) {
                    try {
                        long value = Long.parseLong(args[1].trim());
                        if (value < 0 || value > MaintenanceEngine.MAX_AUTO_OFF_MINUTES) {
                            out.add("Minutes must be between 0 and " + MaintenanceEngine.MAX_AUTO_OFF_MINUTES + " (0 = no automatic end).");
                            return out;
                        }
                        minutes = (int) value;
                    } catch (NumberFormatException ex) {
                        out.add("Minutes must be a whole number.");
                        return out;
                    }
                }
                out.add(engine.on(actor, minutes, "console command").message());
            }
            default -> out.add(USAGE);
        }
        return out;
    }

    private static void status(MaintenanceEngine engine, List<String> out) {
        MaintenanceEngine.Status s = engine.status();
        if (!s.active()) {
            out.add("Maintenance mode is OFF.");
            return;
        }
        out.add("Maintenance mode is ON since " + STAMP.format(Instant.ofEpochMilli(s.since())) + " (switched on by " + s.by() + ").");
        out.add("Whitelist before: " + (s.prevWhitelist() ? "on" : "off") + " (restored when maintenance ends). Online: " + s.onlineStaff() + " staff, "
                + s.onlineOthers() + " others" + (s.kicked() ? " (others were disconnected)." : "."));
        out.add(s.autoOffAt() > 0 ? "Ends automatically at " + STAMP.format(Instant.ofEpochMilli(s.autoOffAt())) + "." : "No automatic end.");
    }
}
