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
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'", Locale.ROOT).withZone(ZoneOffset.UTC);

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

    public static String html(Snapshot s, Settings set, String jsonPath, String badgePath) {
        StringBuilder body = new StringBuilder();
        String tone = s.state() == State.ONLINE ? "ok" : "warn";
        String icon = s.state() == State.ONLINE ? "check_circle" : "construction";
        body.append(M3.banner(icon, "<b>" + M3.esc(s.state().label()) + "</b>" + (s.state() == State.ONLINE ? " &middot; all systems are running" : s.state() == State.MAINTENANCE
                ? " &middot; the server is being worked on" : " &middot; a restart is about to happen"), tone));
        StringBuilder tiles = new StringBuilder();
        if (set.players() && s.players() >= 0) {
            tiles.append(tile("group", "Players online", s.players() + (set.maxPlayers() && s.maxPlayers() > 0 ? " / " + s.maxPlayers() : "")));
        }
        if (set.tps() && s.band() != null) {
            tiles.append(tile("speed", "Performance", s.band().label() + (set.tpsNumbers() && !Double.isNaN(s.tpsValue())
                    ? " (" + String.format(Locale.ROOT, "%.1f", s.tpsValue()) + " TPS)" : "")));
        }
        if (set.uptime()) {
            tiles.append(tile("schedule", "Uptime 24 hours", pct(s.uptime24h())));
            tiles.append(tile("calendar_view_week", "Uptime 7 days", pct(s.uptime7d())));
            tiles.append(tile("calendar_month", "Uptime 30 days", pct(s.uptime30d())));
        }
        if (tiles.length() > 0) {
            body.append("<div style=\"display:grid;grid-template-columns:repeat(auto-fit,minmax(min(200px,100%),1fr));gap:12px\">").append(tiles).append("</div>");
        }
        if (set.uptime() && !s.days().isEmpty() && s.days().stream().anyMatch(d -> d.percent() >= 0 || d.plannedMinutes() > 0)) {
            body.append(strip(s.days(), s.uptime30d()));
        } else if (set.uptime() && s.dailyBars() != null && s.dailyBars().stream().anyMatch(v -> v >= 0)) {
            body.append("<div><div style=\"font-size:13px;color:var(--onv);margin-bottom:6px\">Last 30 days</div>"
                    + "<div style=\"display:flex;gap:3px;align-items:flex-end;height:40px\">");
            for (double v : s.dailyBars()) {
                String color = v < 0 ? "var(--schh)" : v >= 99.0 ? "var(--ok,#2e9e5b)" : v >= 95.0 ? "#d9a21b" : "#cf4a3d";
                int height = v < 0 ? 10 : Math.max(10, (int) Math.round(v * 0.4));
                body.append("<div title=\"").append(v < 0 ? "no data" : String.format(Locale.ROOT, "%.2f%%", v)).append("\" style=\"flex:1;height:").append(height)
                        .append("px;border-radius:3px;background:").append(color).append("\"></div>");
            }
            body.append("</div></div>");
        }
        if (set.maintenance()) {
            if (s.maintenanceActive()) {
                body.append(M3.banner("construction", "Maintenance is in progress.", "warn"));
            }
            if (s.nextRestartAt() > 0) {
                body.append(M3.row("event", "Planned restart", M3.esc(STAMP.format(Instant.ofEpochMilli(s.nextRestartAt()))), null, "20px"));
            }
        }
        if (set.incidents()) {
            body.append("<div><h2 style=\"margin:0 0 8px;font-size:18px\">Incidents</h2>");
            if (s.incidents().isEmpty()) {
                body.append("<div style=\"color:var(--onv)\">No incidents in the last ").append(set.keepDays()).append(" days.</div>");
            } else {
                body.append("<div style=\"display:flex;flex-direction:column;gap:10px\">");
                for (Incident i : s.incidents()) {
                    String chip = i.status().open() ? M3.chip(statusLabel(i.status()), i.impact() == Incidents.Impact.MAJOR ? "err" : "warn") : M3.chip("Resolved", "ok");
                    body.append("<div style=\"padding:14px 16px;border-radius:20px;background:var(--sc2);color:var(--osc2);display:flex;flex-direction:column;gap:6px\">")
                            .append("<div style=\"display:flex;gap:10px;align-items:center;flex-wrap:wrap\"><b style=\"flex:1;min-width:0;overflow-wrap:anywhere\">").append(M3.esc(i.title())).append("</b>")
                            .append(chip).append("</div>");
                    if (!i.text().isEmpty()) {
                        body.append("<div style=\"white-space:pre-wrap;overflow-wrap:anywhere\">").append(M3.esc(i.text())).append("</div>");
                    }
                    body.append("<div style=\"font-size:12px;opacity:.8\">Started ").append(M3.esc(STAMP.format(Instant.ofEpochMilli(i.createdAt()))));
                    if (i.resolvedAt() > 0) {
                        body.append(" &middot; resolved ").append(M3.esc(STAMP.format(Instant.ofEpochMilli(i.resolvedAt()))));
                    }
                    body.append("</div></div>");
                }
                body.append("</div>");
            }
            body.append("</div>");
        }
        body.append("<div style=\"font-size:12px;color:var(--onv)\">Updated ").append(M3.esc(STAMP.format(Instant.ofEpochMilli(s.generatedAt()))))
                .append(" &middot; <a href=\"").append(M3.esc(jsonPath)).append("\" style=\"color:inherit\">JSON</a>");
        if (set.badge()) {
            body.append(" &middot; <a href=\"").append(M3.esc(badgePath)).append("\" style=\"color:inherit\">Badge</a>");
        }
        body.append("</div><script>setTimeout(function(){location.reload();},60000);</script>");
        return PublicUi.page("Status", PublicUi.card("monitor_heart", "Server status", s.name(), "", body.toString(), 760));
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

    private static String tile(String icon, String label, String value) {
        return "<div style=\"padding:14px 16px;border-radius:20px;background:var(--sc2);color:var(--osc2);display:flex;gap:12px;align-items:center\">"
                + "<span class=\"material-symbols-rounded\">" + icon + "</span><div style=\"min-width:0\"><div style=\"font-size:12px;opacity:.8\">" + M3.esc(label)
                + "</div><div style=\"font-size:18px;font-weight:650;overflow-wrap:anywhere\">" + M3.esc(value) + "</div></div></div>";
    }

    private static String pct(Double value) {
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
