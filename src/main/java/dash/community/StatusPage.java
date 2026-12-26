package dash.community;

import dash.community.Incidents.Incident;
import dash.community.StatusView.Band;
import dash.community.StatusView.DayBar;
import dash.community.StatusView.Mood;
import dash.community.StatusView.Settings;
import dash.community.StatusView.Snapshot;
import dash.web.M3;
import dash.web.PublicKit;
import dash.web.PublicKit.Role;
import dash.web.PublicKit.Tone;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * The public status page. The headline band changes with the mood of the server (calm green, amber, blue for maintenance, red for an
 * outage: colour, shape, icon and words), then the tiles the owner switched on, the 30-day strip with a tooltip for every day, the
 * maintenance notices and the incidents as a timeline. {@code status.js} refreshes everything in the {@code data-st-live} region about
 * every 30 seconds and lets the colours glide to the new mood. Every widget is opt-in; the page shows no names, addresses or versions.
 * Markup comes from {@link PublicKit}, the look from {@code web/pub/status.css}. Platform free.
 */
final class StatusPage {
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.ROOT).withZone(ZoneOffset.UTC);
    private static final long DAY_MILLIS = 86_400_000L;

    // heartbeat lines for the band, one per mood (viewBox 0 0 600 120): steady, uneven, paused, flat
    private static final String PULSE_OK = "M0 70 H90 l12 -10 l12 10 H190 l12 -52 l20 96 l14 -44 H300 l12 -10 l12 10 H400 l12 -52 l20 96 l14 -44 H520 l12 -10 l12 10 H600";
    private static final String PULSE_DEGRADED = "M0 70 H70 l10 -26 l12 52 l10 -26 H170 l14 -8 l14 8 H280 l9 -16 l10 32 l9 -16 H380 l18 -60 l14 100 l12 -40 H470 l8 -6 l8 6 H600";
    private static final String PULSE_MAINTENANCE = "M0 70 H160 l20 -26 l20 26 H300 l20 26 l20 -26 H460 l20 -26 l20 26 H600";
    private static final String PULSE_OUTAGE = "M0 70 H220 M262 70 H340 M382 70 H600";

    private StatusPage() {
    }

    static String html(Snapshot s, Settings set, String jsonPath, String badgePath) {
        Mood mood = StatusView.mood(s, set);
        StringBuilder b = new StringBuilder();
        b.append("<div class=\"pk-st-live\" data-st-live data-st-mood=\"").append(mood.key()).append("\" data-st-sig=\"").append(signature(s, set, mood)).append("\">");
        b.append(hero(s, mood));
        b.append("<div class=\"pk-st-body\">");
        b.append(notices(s, set));
        List<String> tiles = tiles(s, set);
        if (!tiles.isEmpty()) {
            b.append("<div class=\"pk-st-tiles\" data-n=\"").append(tiles.size()).append("\">").append(String.join("", tiles)).append("</div>");
        }
        List<DayBar> days = days(s, set);
        if (!days.isEmpty()) {
            b.append(strip(days, s.uptime30d()));
        }
        if (set.incidents()) {
            b.append(incidents(s, set));
        }
        b.append("</div></div>");
        b.append("<footer class=\"pk-st-foot\"><span>").append("<span>Updated</span> <time data-st-updated data-pk-time=\"").append(s.generatedAt()).append("\" title=\"")
                .append(M3.esc(PublicKit.stampUtc(s.generatedAt()))).append("\">").append(M3.esc(PublicKit.stampUtc(s.generatedAt()))).append("</time></span>")
                .append("<a href=\"").append(M3.esc(jsonPath)).append("\">JSON</a>");
        if (set.badge()) {
            b.append("<a href=\"").append(M3.esc(badgePath)).append("\">Badge</a>");
        }
        b.append("<span class=\"pk-st-poll pk-js-only\" data-st-poll data-state=\"live\"><i aria-hidden=\"true\"></i><span data-st-poll-text>Updates automatically</span></span></footer>");
        return PublicKit.page("Status", role(mood), "status", b.toString());
    }

    static Role role(Mood mood) {
        return switch (mood) {
            case OPERATIONAL -> Role.OK;
            case DEGRADED -> Role.WARN;
            case MAINTENANCE -> Role.INFO;
            case OUTAGE -> Role.DANGER;
        };
    }

    /** A short fingerprint of everything the live region shows (not the time of the snapshot): status.js swaps the region only when it changed. */
    static String signature(Snapshot s, Settings set, Mood mood) {
        int h = Objects.hash(mood, s.state(), s.players(), s.maxPlayers(), s.band(), set.tpsNumbers() ? Math.round(s.tpsValue() * 10) : 0, s.uptime24h(), s.uptime7d(), s.uptime30d(),
                s.dailyBars(), s.days(), s.incidents(), s.maintenanceActive(), s.nextRestartAt(), set);
        return Integer.toHexString(h);
    }

    // ------------------------------------------------------------------ the band

    /** The headline of the band for a mood. */
    static String title(Mood mood, StatusView.State state) {
        return switch (mood) {
            case OUTAGE -> "We have a problem";
            case MAINTENANCE -> state == StatusView.State.RESTARTING ? "Restarting soon" : "Under maintenance";
            case DEGRADED -> "Running a little slow";
            default -> "All systems operational";
        };
    }

    private static String hero(Snapshot s, Mood mood) {
        String icon;
        String title = title(mood, s.state());
        String lead;
        int[] shapes;
        String pulse;
        switch (mood) {
            case OUTAGE -> {
                icon = "error";
                lead = "Something is not working right now. Staff know about it and are on it.";
                shapes = new int[] {1, 4};
                pulse = PULSE_OUTAGE;
            }
            case MAINTENANCE -> {
                icon = "construction";
                lead = s.state() == StatusView.State.RESTARTING ? "A restart is about to happen. It only takes a moment."
                        : "Staff are working on the server. It will be back soon.";
                shapes = new int[] {2, 4};
                pulse = PULSE_MAINTENANCE;
            }
            case DEGRADED -> {
                icon = "speed";
                lead = "The server is online, but things may feel slower than usual.";
                shapes = new int[] {1, 2};
                pulse = PULSE_DEGRADED;
            }
            default -> {
                icon = "check_circle";
                lead = "The server is online and everything works as it should.";
                shapes = new int[] {0, 3};
                pulse = PULSE_OK;
            }
        }
        Tone chipTone = Tone.GLASS;
        String eyebrow = PublicKit.chip("dns", s.name(), chipTone) + PublicKit.chip(s.state() == StatusView.State.ONLINE ? "wifi" : "pause_circle", s.state().label(), chipTone);
        String art = "<svg class=\"pk-st-pulse\" viewBox=\"0 0 600 120\" preserveAspectRatio=\"none\" aria-hidden=\"true\" focusable=\"false\"><path class=\"base\" d=\"" + pulse
                + "\"/><path class=\"glow\" d=\"" + pulse + "\" pathLength=\"1000\"/></svg>";
        return PublicKit.hero(icon, shapes, eyebrow, title, lead, "", art, "pk-st-hero");
    }

    // ------------------------------------------------------------------ notices and tiles

    private static String notices(Snapshot s, Settings set) {
        StringBuilder b = new StringBuilder();
        Incident now = set.incidents() ? current(s) : null;
        if (now != null) {
            String text = now.text().length() > 260 ? now.text().substring(0, 260).stripTrailing() + "\u2026" : now.text();
            b.append(PublicKit.banner(now.impact() == Incidents.Impact.MAJOR ? Tone.ERROR : now.impact() == Incidents.Impact.MAINTENANCE ? Tone.TERTIARY : Tone.WARN,
                    now.impact() == Incidents.Impact.MAJOR ? "error" : now.impact() == Incidents.Impact.MAINTENANCE ? "construction" : "info", now.title(), text, ""));
        }
        if (!set.maintenance()) {
            return b.toString();
        }
        if (s.maintenanceActive()) {
            b.append(PublicKit.banner(Tone.SECONDARY, "construction", "Maintenance is in progress.", "Parts of the server may be unavailable for a while.", ""));
        }
        if (s.nextRestartAt() > 0) {
            b.append(PublicKit.banner(Tone.TERTIARY, "event", "Planned restart", "", "<p>" + PublicKit.until(s.nextRestartAt(), s.generatedAt(), "The server restarts in {0}.")
                    + "</p><p class=\"pk-banner-sub\"><span>At</span> <time>" + M3.esc(PublicKit.stampUtc(s.nextRestartAt())) + "</time></p>"));
        }
        return b.toString();
    }

    /** The open incident a visitor most wants to read first: a major one, else a maintenance notice, else a minor one (newest first within a kind). */
    private static Incident current(Snapshot s) {
        Incident best = null;
        for (Incident i : s.incidents()) {
            if (i.status().open() && (best == null || rank(i) > rank(best))) {
                best = i;
            }
        }
        return best;
    }

    private static int rank(Incident i) {
        return switch (i.impact()) {
            case MAJOR -> 3;
            case MAINTENANCE -> 2;
            default -> 1;
        };
    }

    private static List<String> tiles(Snapshot s, Settings set) {
        List<String> b = new ArrayList<>();
        if (set.players() && s.players() >= 0) {
            boolean max = set.maxPlayers() && s.maxPlayers() > 0;
            b.add(PublicKit.stat("group", "Players online", s.players() + (max ? " / " + s.maxPlayers() : ""), "", Tone.PRIMARY, max ? Math.min(100, s.players() * 100 / s.maxPlayers()) : -1));
        }
        if (set.tps() && s.band() != null) {
            boolean numbers = set.tpsNumbers() && !Double.isNaN(s.tpsValue());
            Tone tone = s.band() == Band.GOOD ? Tone.OK : s.band() == Band.DEGRADED ? Tone.WARN : Tone.ERROR;
            int meter = numbers ? (int) Math.max(0, Math.min(100, Math.round(s.tpsValue() * 5))) : -1;
            b.add(PublicKit.stat("speed", "Performance", s.band().label(), numbers ? String.format(Locale.ROOT, "%.1f TPS", s.tpsValue()) : "", tone, meter));
        }
        if (set.uptime()) {
            b.add(uptimeTile("schedule", "Uptime 24 hours", s.uptime24h()));
            b.add(uptimeTile("calendar_view_week", "Uptime 7 days", s.uptime7d()));
            b.add(uptimeTile("calendar_month", "Uptime 30 days", s.uptime30d()));
        }
        return b;
    }

    private static String uptimeTile(String icon, String label, Double value) {
        boolean known = value != null && value >= 0;
        Tone tone = !known ? Tone.NEUTRAL : value >= 99.0 ? Tone.OK : value >= 95.0 ? Tone.WARN : Tone.ERROR;
        return PublicKit.stat(icon, label, StatusView.pct(value), "", tone, known ? (int) Math.round(value) : -1);
    }

    // ------------------------------------------------------------------ the 30-day strip

    /** The bars of the strip: the calendar days when known, else the plain percentages (oldest first, the last one is today). */
    private static List<DayBar> days(Snapshot s, Settings set) {
        if (!set.uptime()) {
            return List.of();
        }
        if (!s.days().isEmpty()) {
            return s.days().stream().anyMatch(d -> d.percent() >= 0 || d.plannedMinutes() > 0) ? s.days() : List.of();
        }
        List<Double> bars = s.dailyBars();
        if (bars == null || bars.stream().noneMatch(v -> v >= 0)) {
            return List.of();
        }
        List<DayBar> out = new ArrayList<>();
        long today = Math.floorDiv(s.generatedAt(), DAY_MILLIS) * DAY_MILLIS;
        for (int i = 0; i < bars.size(); i++) {
            out.add(new DayBar(today - (long) (bars.size() - 1 - i) * DAY_MILLIS, bars.get(i), 0, 0, -1));
        }
        return out;
    }

    static String level(DayBar d) {
        if (d.maintenanceOnly()) {
            return "maint";
        }
        double v = d.percent();
        return v < 0 ? "none" : v >= 99.0 ? "ok" : v >= 95.0 ? "warn" : "bad";
    }

    private static String strip(List<DayBar> days, Double overall) {
        StringBuilder b = new StringBuilder("<section class=\"pk-card pk-st-stripcard\"><h2><span class=\"material-symbols-rounded\" aria-hidden=\"true\">calendar_month</span>Last 30 days")
                .append("<span class=\"pk-st-total\">").append(M3.esc(StatusView.pct(overall))).append("</span></h2>")
                .append("<div class=\"pk-st-strip\" role=\"list\" aria-label=\"").append(M3.esc("Uptime 30 days: " + StatusView.pct(overall))).append("\">");
        for (DayBar d : days) {
            String level = level(d);
            b.append("<span class=\"pk-st-day\" role=\"listitem\" tabindex=\"0\" data-level=\"").append(level).append("\"><span class=\"pk-st-bar\"></span><span class=\"pk-st-tip\" role=\"tooltip\">")
                    .append("<b>").append(DAY.format(Instant.ofEpochMilli(d.dayStartMillis()))).append("</b>");
            if (d.maintenanceOnly()) {
                b.append("<span>Maintenance</span>");
            } else if (d.percent() < 0) {
                b.append("<span>No data</span>");
            } else {
                b.append("<span>").append(String.format(Locale.ROOT, "%.2f%%", d.percent())).append("</span>");
                if (d.plannedMinutes() > 0) {
                    b.append("<span>Maintenance</span>");
                }
            }
            if (d.incidents() > 0) {
                b.append("<span>").append(PublicKit.fmt(d.incidents() == 1 ? "{0} incident" : "{0} incidents", d.incidents())).append("</span>");
            }
            b.append("</span></span>");
        }
        return b.append("</div><div class=\"pk-st-axis\"><span>30 days ago</span><span>Today</span></div>")
                .append("<ul class=\"pk-st-legend\" aria-hidden=\"true\"><li data-level=\"ok\">Up</li><li data-level=\"warn\">Some downtime</li><li data-level=\"bad\">Down</li><li data-level=\"maint\">Maintenance</li><li data-level=\"none\">No data</li></ul>")
                .append("</section>").toString();
    }

    // ------------------------------------------------------------------ incidents

    private static String incidents(Snapshot s, Settings set) {
        StringBuilder b = new StringBuilder("<section class=\"pk-card pk-st-incidents\"><h2><span class=\"material-symbols-rounded\" aria-hidden=\"true\">history</span>Incidents</h2>");
        if (s.incidents().isEmpty()) {
            b.append("<div class=\"pk-st-calm\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">celebration</span><span>")
                    .append(PublicKit.fmt("No incidents in the last {0} days.", set.keepDays())).append("</span></div>");
        } else {
            b.append("<ol class=\"pk-st-inc\">");
            for (Incident i : s.incidents()) {
                boolean open = i.status().open();
                String impact = i.impact().name().toLowerCase(Locale.ROOT);
                String chip = open ? PublicKit.chip(i.impact() == Incidents.Impact.MAINTENANCE ? "construction" : "pending", StatusView.statusLabel(i.status()),
                        i.impact() == Incidents.Impact.MAJOR ? Tone.ERROR : i.impact() == Incidents.Impact.MAINTENANCE ? Tone.TERTIARY : Tone.WARN)
                        : PublicKit.chip("check", "Resolved", Tone.OK);
                b.append("<li class=\"pk-st-item\" data-impact=\"").append(impact).append("\" data-open=\"").append(open ? "1" : "0").append("\"><span class=\"pk-st-dot\" aria-hidden=\"true\"><span class=\"material-symbols-rounded\">")
                        .append(open ? (i.impact() == Incidents.Impact.MAINTENANCE ? "construction" : "priority_high") : "check").append("</span></span><div class=\"pk-st-inc-body\">")
                        .append("<div class=\"pk-st-inc-head\"><b>").append(M3.esc(i.title())).append("</b>").append(chip).append("</div>");
                if (!i.text().isEmpty()) {
                    b.append("<p>").append(M3.esc(i.text())).append("</p>");
                }
                b.append("<div class=\"pk-st-inc-meta\"><span><span>Started</span> <time title=\"").append(M3.esc(PublicKit.stampUtc(i.createdAt()))).append("\">")
                        .append(M3.esc(PublicKit.stampUtc(i.createdAt()))).append("</time></span>");
                if (i.resolvedAt() > 0) {
                    b.append("<span><span>Resolved</span> <time title=\"").append(M3.esc(PublicKit.stampUtc(i.resolvedAt()))).append("\">").append(M3.esc(PublicKit.stampUtc(i.resolvedAt()))).append("</time></span>");
                }
                b.append("</div></div></li>");
            }
            b.append("</ol>");
        }
        return b.append("</section>").toString();
    }
}
