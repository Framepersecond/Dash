package dash.community;

import dash.community.Incidents.Incident;
import dash.mcp.McpJson;
import dash.web.M3;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * What the public status page knows and how it is shown: the settings (every widget is opt-in), the snapshot (only values
 * that may be public: no names, no addresses, no versions), and the HTML page, the JSON document and the SVG badge made from
 * a snapshot. Everything a visitor can see passes through {@link M3#esc} or the JSON writer. Platform free.
 */
public final class StatusView {
    private StatusView() {
    }

    public enum State {
        ONLINE, MAINTENANCE, RESTARTING;

        public String label() {
            return switch (this) {
                case ONLINE -> "Online";
                case MAINTENANCE -> "Maintenance";
                case RESTARTING -> "Restarting soon";
            };
        }
    }

    public enum Band {
        GOOD, DEGRADED, BAD;

        public static Band of(double tps) {
            return tps >= 18.0 ? GOOD : tps >= 15.0 ? DEGRADED : BAD;
        }

        public String label() {
            return switch (this) {
                case GOOD -> "Running smoothly";
                case DEGRADED -> "Slightly slow";
                case BAD -> "Lagging";
            };
        }
    }

    /**
     * The mood of the page: it picks the colour, the shape and the words of the headline band. Worst first: a major open incident is an
     * outage, maintenance (or a restart in its countdown, or an open maintenance notice) is maintenance, a slow server or an open minor
     * incident is degraded, everything else is operational. Only what the page may show counts: without the performance widget the
     * speed is not looked at, and incidents are only there when the incident widget is on.
     */
    public enum Mood {
        OPERATIONAL, DEGRADED, MAINTENANCE, OUTAGE;

        public String key() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public static Mood mood(Snapshot s, Settings set) {
        boolean major = false;
        boolean notice = false;
        boolean minor = false;
        if (set.incidents()) {
            for (Incident i : s.incidents()) {
                if (!i.status().open()) {
                    continue;
                }
                switch (i.impact()) {
                    case MAJOR -> major = true;
                    case MAINTENANCE -> notice = true;
                    case MINOR -> minor = true;
                    default -> {
                    }
                }
            }
        }
        if (major) {
            return Mood.OUTAGE;
        }
        if (s.state() != State.ONLINE || s.maintenanceActive() || notice) {
            return Mood.MAINTENANCE;
        }
        if (minor || (set.tps() && s.band() != null && s.band() != Band.GOOD)) {
            return Mood.DEGRADED;
        }
        return Mood.OPERATIONAL;
    }

    /** The settings; the default of every widget except the basic online state is off or conservative. */
    public record Settings(boolean enabled, String name, boolean players, boolean maxPlayers, boolean tps, boolean tpsNumbers,
            boolean uptime, boolean incidents, boolean maintenance, boolean badge, int keepDays) {
        public static final String P = "features.community-status.";

        public static Settings defaults() {
            return new Settings(false, "Server", false, false, false, false, true, true, true, false, 14);
        }
    }

    /** The values of one moment. A null/negative value means "this widget is not shown". */
    public record Snapshot(long generatedAt, String name, State state, int players, int maxPlayers, Band band, double tpsValue,
            Double uptime24h, Double uptime7d, Double uptime30d, List<Double> dailyBars, List<Incident> incidents, boolean maintenanceActive,
            long nextRestartAt, long lastSeenAt, List<DayBar> days) {
        public Snapshot {
            days = days == null ? List.of() : List.copyOf(days);
        }

        /** Without calendar days: the strip falls back to {@link #dailyBars}. */
        public Snapshot(long generatedAt, String name, State state, int players, int maxPlayers, Band band, double tpsValue,
                Double uptime24h, Double uptime7d, Double uptime30d, List<Double> dailyBars, List<Incident> incidents, boolean maintenanceActive,
                long nextRestartAt, long lastSeenAt) {
            this(generatedAt, name, state, players, maxPlayers, band, tpsValue, uptime24h, uptime7d, uptime30d, dailyBars, incidents,
                    maintenanceActive, nextRestartAt, lastSeenAt, List.of());
        }
    }

    /**
     * One bar of the 30-day strip: a calendar day (UTC). {@code percent} is -1 without data; {@code plannedMinutes} are
     * maintenance/announced restarts; {@code incidents} is -1 when incident counts are not shown (the widget is off).
     */
    public record DayBar(long dayStartMillis, double percent, int downMinutes, int plannedMinutes, int incidents) {
        public boolean maintenanceOnly() {
            return percent < 0 && plannedMinutes > 0;
        }
    }

    /**
     * Turns calendar days into bars and counts the incidents that were open on each day. Pass only the incidents the viewer
     * may see (the public page passes its visible list, never more); {@code null} hides the counts.
     */
    public static List<DayBar> dayBars(List<Uptime.Day> days, List<Incident> incidents, long now) {
        List<DayBar> out = new ArrayList<>();
        for (Uptime.Day d : days) {
            long start = d.startMinute() * 60_000L;
            long end = start + 86_400_000L;
            int count = -1;
            if (incidents != null) {
                count = 0;
                for (Incident i : incidents) {
                    long from = i.createdAt();
                    long to = i.resolvedAt() > 0 ? i.resolvedAt() : now;
                    if (from < end && to >= start) {
                        count++;
                    }
                }
            }
            out.add(new DayBar(start, d.percent(), d.down(), d.planned(), count));
        }
        return out;
    }

    // ------------------------------------------------------------------ JSON

    public static String json(Snapshot s, Settings set) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("generatedAt", s.generatedAt());
        out.put("name", s.name());
        out.put("status", s.state().name().toLowerCase(Locale.ROOT));
        out.put("lastSeen", s.lastSeenAt());
        if (set.players() && s.players() >= 0) {
            Map<String, Object> p = new LinkedHashMap<>();
            p.put("online", (long) s.players());
            if (set.maxPlayers() && s.maxPlayers() > 0) {
                p.put("max", (long) s.maxPlayers());
            }
            out.put("players", p);
        }
        if (set.tps() && s.band() != null) {
            Map<String, Object> t = new LinkedHashMap<>();
            t.put("band", s.band().name().toLowerCase(Locale.ROOT));
            if (set.tpsNumbers() && !Double.isNaN(s.tpsValue())) {
                t.put("tps", Math.round(s.tpsValue() * 10.0) / 10.0);
            }
            out.put("performance", t);
        }
        if (set.uptime()) {
            Map<String, Object> u = new LinkedHashMap<>();
            u.put("24h", s.uptime24h());
            u.put("7d", s.uptime7d());
            u.put("30d", s.uptime30d());
            out.put("uptime", u);
        }
        if (set.incidents()) {
            List<Object> list = new ArrayList<>();
            for (Incident i : s.incidents()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", i.id());
                m.put("title", i.title());
                m.put("text", i.text());
                m.put("status", i.status().name().toLowerCase(Locale.ROOT));
                m.put("impact", i.impact().name().toLowerCase(Locale.ROOT));
                m.put("createdAt", i.createdAt());
                m.put("resolvedAt", i.resolvedAt() > 0 ? (Object) i.resolvedAt() : null);
                list.add(m);
            }
            out.put("incidents", list);
        }
        if (set.maintenance()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("active", s.maintenanceActive());
            m.put("nextRestartAt", s.nextRestartAt() > 0 ? (Object) s.nextRestartAt() : null);
            out.put("maintenance", m);
        }
        return McpJson.write(out).replace("<", "\\u003c").replace(">", "\\u003e");
    }

    // ------------------------------------------------------------------ badge

    /** A flat two-part badge. {@code type}: status (default) or uptime. */
    public static String badge(Snapshot s, Settings set, String type) {
        String label;
        String value;
        String color;
        if ("uptime".equals(type) && set.uptime() && s.uptime30d() != null && s.uptime30d() >= 0) {
            label = "uptime 30d";
            value = String.format(Locale.ROOT, "%.2f%%", s.uptime30d());
            color = s.uptime30d() >= 99.0 ? "#2e9e5b" : s.uptime30d() >= 95.0 ? "#d9a21b" : "#cf4a3d";
        } else {
            label = "server";
            value = s.state().name().toLowerCase(Locale.ROOT);
            color = s.state() == State.ONLINE ? "#2e9e5b" : "#d9a21b";
        }
        int lw = 14 + label.length() * 6;
        int vw = 14 + value.length() * 6;
        return "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"" + (lw + vw) + "\" height=\"20\" role=\"img\" aria-label=\"" + M3.esc(label + ": " + value) + "\">"
                + "<title>" + M3.esc(label + ": " + value) + "</title>"
                + "<clipPath id=\"r\"><rect width=\"" + (lw + vw) + "\" height=\"20\" rx=\"4\" fill=\"#fff\"/></clipPath>"
                + "<g clip-path=\"url(#r)\"><rect width=\"" + lw + "\" height=\"20\" fill=\"#555\"/><rect x=\"" + lw + "\" width=\"" + vw + "\" height=\"20\" fill=\"" + color + "\"/></g>"
                + "<g fill=\"#fff\" text-anchor=\"middle\" font-family=\"Verdana,Geneva,DejaVu Sans,sans-serif\" font-size=\"11\">"
                + "<text x=\"" + (lw / 2) + "\" y=\"14\">" + M3.esc(label) + "</text><text x=\"" + (lw + vw / 2) + "\" y=\"14\">" + M3.esc(value) + "</text></g></svg>";
    }

    // ------------------------------------------------------------------ HTML

    /** The public page (see {@link StatusPage}). */
    public static String html(Snapshot s, Settings set, String jsonPath, String badgePath) {
        return StatusPage.html(s, set, jsonPath, badgePath);
    }

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.ROOT).withZone(ZoneOffset.UTC);

    /** The public 30-day strip (no minute counts). */
    public static String strip(List<DayBar> days, Double overall) {
        return strip(days, overall, false);
    }

    /**
     * A strip with one bar per day, coloured by availability (green from 99 %, amber from 95 %, red below, blue for a day with
     * only maintenance, grey without data), a tooltip per bar and the overall percentage. {@code detail} adds the down and
     * maintenance minutes to the tooltips (staff pages only).
     */
    public static String strip(List<DayBar> days, Double overall, boolean detail) {
        StringBuilder b = new StringBuilder("<div class=\"dash-uptime-strip\"><div style=\"display:flex;gap:8px;align-items:baseline;margin-bottom:6px\">")
                .append("<span style=\"font-size:13px;color:var(--onv);flex:1\">Last 30 days</span>")
                .append("<span style=\"font-size:13px;font-weight:650\">").append(M3.esc(pct(overall))).append("</span>")
                .append("<span style=\"font-size:12px;color:var(--onv)\">uptime</span></div>")
                .append("<div role=\"img\" aria-label=\"").append(M3.esc("Uptime 30 days: " + pct(overall)))
                .append("\" style=\"display:flex;gap:3px;align-items:flex-end;height:40px\">");
        for (DayBar d : days) {
            double v = d.percent();
            String color = d.maintenanceOnly() ? "#3b7bd4" : v < 0 ? "var(--schh)" : v >= 99.0 ? "var(--ok,#2e9e5b)" : v >= 95.0 ? "#d9a21b" : "#cf4a3d";
            int height = v < 0 ? (d.maintenanceOnly() ? 40 : 10) : Math.max(10, (int) Math.round(v * 0.4));
            StringBuilder tip = new StringBuilder(DAY.format(Instant.ofEpochMilli(d.dayStartMillis()))).append(": ")
                    .append(v < 0 ? (d.maintenanceOnly() ? "maintenance" : "no data") : String.format(Locale.ROOT, "%.2f%%", v));
            if (d.incidents() >= 0) {
                tip.append(", ").append(d.incidents()).append(d.incidents() == 1 ? " incident" : " incidents");
            }
            if (detail) {
                if (d.downMinutes() > 0) {
                    tip.append(", ").append(d.downMinutes()).append(" min down");
                }
                if (d.plannedMinutes() > 0) {
                    tip.append(", ").append(d.plannedMinutes()).append(" min maintenance");
                }
            } else if (d.plannedMinutes() > 0 && v >= 0) {
                tip.append(", maintenance");
            }
            b.append("<div title=\"").append(M3.esc(tip.toString())).append("\" style=\"flex:1;height:").append(height)
                    .append("px;border-radius:3px;background:").append(color).append("\"></div>");
        }
        return b.append("</div><div style=\"display:flex;justify-content:space-between;font-size:11px;color:var(--onv);margin-top:4px\">")
                .append("<span>30 days ago</span><span>Today</span></div></div>").toString();
    }

    static String pct(Double value) {
        return value == null || value < 0 ? "no data yet" : String.format(Locale.ROOT, "%.2f%%", value);
    }

    public static String statusLabel(Incidents.Status status) {
        return switch (status) {
            case INVESTIGATING -> "Investigating";
            case IDENTIFIED -> "Identified";
            case MONITORING -> "Monitoring";
            case RESOLVED -> "Resolved";
        };
    }
}
