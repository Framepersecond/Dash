package dash.restart;

import dash.ops.OpsUi;
import dash.ops.PropsFile;
import dash.web.M3;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * The markup of the restart page: a hero that says what happens next (or what is happening now), a week view of the planned
 * restarts, the schedules with their forms, the countdown tool with a preview of what players read, the quiet-window
 * suggestion and the settings in groups. All forms and field names are the ones the module's routes always had; this class
 * only decides how they look. Platform free.
 */
final class RestartView {
    private static final String PAGE = RestartModule.PAGE;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE", Locale.ENGLISH);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);
    private static final DateTimeFormatter LONG = DateTimeFormatter.ofPattern("EEEE, d MMMM 'at' HH:mm", Locale.ENGLISH);
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH);
    private static final String[] DAYS = {"mon", "tue", "wed", "thu", "fri", "sat", "sun"};
    private static final String[] DAY_LETTERS = {"Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"};

    private RestartView() {
    }

    /** Everything the page needs, read once by the module. */
    record Model(RestartEngine.Status status, RestartEngine.Settings settings, String zoneRaw, boolean admin, boolean write,
            Optional<RestartPlatform.QuietWindow> window, long now) {
    }

    static String body(Model m) {
        RestartEngine.Status s = m.status();
        StringBuilder b = new StringBuilder();
        b.append(hero(m));
        StringBuilder main = new StringBuilder();
        main.append(weekCard(m));
        main.append(schedulesCard(m));
        StringBuilder side = new StringBuilder();
        if (m.write()) {
            side.append(toolCard(m));
        }
        side.append(windowCard(m));
        side.append(settingsCard(m));
        b.append("<div class=\"ops-cols\"><div class=\"ops-main\">").append(main).append("</div><div class=\"ops-side\">").append(side).append("</div></div>");
        b.append(OpsUi.callout("plain", "shield", "The guardrails of the Intelligence page (reason, player limit, verified backup, maintenance hours, dual control) are checked for the action \"restart\": "
                + "for a manual restart when you start the countdown, for a scheduled one at the moment of the restart. A scheduled restart that a guardrail refuses is skipped and the staff are told."));
        return b.toString();
    }

    // ------------------------------------------------------------------ hero

    private static String hero(Model m) {
        RestartEngine.Status s = m.status();
        ZoneId zone = s.zone();
        List<RestartSchedule.Entry> on = s.schedules().stream().filter(RestartSchedule.Entry::enabled).toList();
        String zoneChip = OpsUi.hline(zone.toString());
        String stateChip = OpsUi.hchip(s.enabled() ? "event_available" : "event_busy", s.enabled() ? "Scheduled restarts on" : "Scheduled restarts off");
        String tone;
        String icon;
        String kicker;
        String title;
        String sub;
        int shape;
        String extra = null;
        switch (s.phase()) {
            case COUNTDOWN -> {
                tone = "warn";
                icon = "timer";
                shape = 1;
                kicker = s.source() == RestartEngine.Source.MANUAL ? "Restart countdown (started by " + s.actor() + ")" : "Scheduled restart countdown";
                title = "<span class=\"rs-clock\" data-ops-count=\"" + s.targetMillis() + "\" data-fmt=\"clock\" data-done=\"Restarting now\"></span>";
                sub = "Restart in " + M3.esc(Countdown.words(s.remainingSeconds())) + " &middot; at " + M3.esc(RestartConsole.format(s.targetMillis(), zone))
                        + (s.forced() ? " &middot; started although players were online" : "")
                        + (s.reason().isBlank() ? "" : " &middot; " + M3.esc(s.reason()));
                long lead = Math.max(60, Countdown.leadSeconds(m.settings().marks()));
                extra = ring(s.targetMillis(), lead);
            }
            case WAITING_QUIET -> {
                tone = "tertiary";
                icon = "hourglass_top";
                shape = 8;
                kicker = "Scheduled restart";
                title = "Waiting for a quiet moment";
                sub = s.players() + " players online &middot; waiting for " + s.waitedMillis() / 1000 + " s. The restart starts when at most "
                        + m.settings().quietMaxPlayers() + " are online, or after " + m.settings().quietMaxWaitMinutes() + " minutes at the latest.";
            }
            default -> {
                if (s.enabled() && s.nextMillis() > 0) {
                    tone = "primary";
                    icon = "event_upcoming";
                    shape = 4;
                    kicker = s.nextSkipped() ? "Next restart (the one before it is skipped)" : "Next restart";
                    title = "in " + OpsUi.count(s.nextMillis(), "words", null);
                    extra = ring(s.nextMillis(), 86400);
                    sub = M3.esc(Instant.ofEpochMilli(s.nextMillis()).atZone(zone).format(LONG)) + " &middot; " + M3.esc(s.nextLabel()) + " &middot; times in " + M3.esc(zone.toString()) + ".";
                } else {
                    tone = "neutral";
                    icon = s.enabled() ? "event_busy" : "event_repeat";
                    shape = 2;
                    kicker = "Next restart";
                    title = "No restart planned";
                    extra = "<div class=\"rs-ring idle\" aria-hidden=\"true\"><svg viewBox=\"0 0 120 120\"><circle class=\"bg\" cx=\"60\" cy=\"60\" r=\"52\"/></svg></div>";
                    sub = (s.enabled() ? "Add a schedule below. " : "Scheduled restarts are switched off. ")
                            + "Times are shown in " + M3.esc(zone.toString()) + (!s.enabled() && !s.schedules().isEmpty() ? ". " + s.schedules().size() + " saved "
                            + (s.schedules().size() == 1 ? "schedule waits" : "schedules wait") + " for you to switch them on." : ".");
                }
            }
        }
        long planned = RestartTimeline.week(s.schedules(), zone, Instant.ofEpochMilli(m.now()), 7, false).stream().mapToLong(d -> d.occurrences().stream().filter(o -> !o.past()).count()).sum();
        String facts = OpsUi.fact("Schedules", on.size() + "<span style=\"font-size:14px;font-weight:500\"> / " + s.schedules().size() + "</span>")
                + OpsUi.fact("Next 7 days", planned + (planned == 1 ? " restart" : " restarts"))
                + OpsUi.fact("Warnings", M3.esc(Countdown.formatMarks(m.settings().marks()).replace(",", " ")));
        String actions = actions(m);
        return OpsUi.hero(tone, shape, stateChip + zoneChip, icon, kicker, title, sub, facts, actions, extra);
    }

    private static String ring(long targetMillis, long totalSeconds) {
        return "<div class=\"rs-ring\" data-at=\"" + targetMillis + "\" data-total=\"" + totalSeconds + "\" aria-hidden=\"true\"><svg viewBox=\"0 0 120 120\"><circle class=\"bg\" cx=\"60\" cy=\"60\" r=\"52\"/>"
                + "<circle class=\"fg\" cx=\"60\" cy=\"60\" r=\"52\" stroke-dasharray=\"326.7\" stroke-dashoffset=\"0\"/></svg></div>";
    }

    private static String actions(Model m) {
        RestartEngine.Status s = m.status();
        if (!m.write()) {
            return "";
        }
        StringBuilder b = new StringBuilder();
        if (s.phase() != RestartEngine.Phase.IDLE) {
            b.append("<form action=\"").append(PAGE).append("/cancel\" method=\"post\" style=\"margin:0\">")
                    .append(M3.button("danger", "cancel", "Cancel the restart", M3.confirm("cancel", "Cancel the restart?",
                            "Players get a message that the restart was cancelled.", "Cancel the restart", false))).append("</form>");
        }
        if (s.enabled() && (s.nextMillis() > 0 || s.nextSkipped())) {
            if (s.nextSkipped()) {
                b.append("<form action=\"").append(PAGE).append("/skip\" method=\"post\" style=\"margin:0\">").append(M3.hidden("undo", "1"))
                        .append(M3.button("outline", "undo", "Do not skip", null)).append("</form>");
            } else if (s.nextMillis() > 0) {
                b.append("<form action=\"").append(PAGE).append("/skip\" method=\"post\" style=\"margin:0\">")
                        .append(M3.button("tonal", "skip_next", "Skip the next restart", null)).append("</form>");
            }
        }
        return b.toString();
    }

    // ------------------------------------------------------------------ week

    private static String weekCard(Model m) {
        RestartEngine.Status s = m.status();
        ZoneId zone = s.zone();
        List<RestartTimeline.Day> week = RestartTimeline.week(s.schedules(), zone, Instant.ofEpochMilli(m.now()), 7, s.enabled() && s.nextSkipped());
        int count = 0;
        for (RestartTimeline.Day d : week) {
            count += d.occurrences().size();
        }
        StringBuilder b = new StringBuilder();
        if (count == 0) {
            b.append(OpsUi.empty("calendar_month", "Nothing planned this week",
                    s.schedules().isEmpty() ? "Add a daily or one-off schedule and its restarts appear here, day by day."
                            : s.enabled() ? "None of the schedules has a restart in the next seven days." : "Scheduled restarts are switched off, so the week stays empty.",
                    m.admin() ? "<a class=\"m3b\" href=\"#rs-add\" data-ops-open=\"rs-add\">" + M3.button("filled", "add", "Add a schedule", "type=\"button\" tabindex=\"-1\"") + "</a>" : null));
        } else {
            b.append("<div class=\"rs-week\"><div class=\"rs-axis\" aria-hidden=\"true\"><span></span><div><i>00</i><i>06</i><i>12</i><i>18</i><i>24</i></div></div>");
            for (RestartTimeline.Day d : week) {
                b.append(dayRow(d, zone, m.now()));
            }
            b.append("</div>");
            b.append("<div class=\"rs-legend\"><span><i class=\"rs-dot next\"></i>Next</span><span><i class=\"rs-dot\"></i>Planned</span><span><i class=\"rs-dot once\"></i>One-off</span>"
                    + "<span><i class=\"rs-dot skip\"></i>Skipped</span><span><i class=\"rs-dot past\"></i>Earlier today</span></div>");
        }
        return OpsUi.card("calendar_view_week", "This week", s.enabled() ? M3.chip(count + (count == 1 ? " restart" : " restarts"), "primary") : M3.chip("Schedules are off", "neutral"), b.toString());
    }

    private static String dayRow(RestartTimeline.Day d, ZoneId zone, long now) {
        LocalDate date = d.date();
        StringBuilder dots = new StringBuilder();
        StringBuilder pills = new StringBuilder();
        List<RestartTimeline.Occurrence> occ = d.occurrences();
        String[] lanes = new String[occ.size()];
        for (int i = 0; i < lanes.length; i++) {
            lanes[i] = "";
            if (i > 0 && RestartTimeline.minuteOfDay(occ.get(i).when(), zone) - RestartTimeline.minuteOfDay(occ.get(i - 1).when(), zone) < 11 * 14.4) {
                if (lanes[i - 1].isEmpty()) {
                    lanes[i - 1] = " lo";
                    lanes[i] = " hi";
                } else {
                    lanes[i] = lanes[i - 1].equals(" hi") ? " lo" : " hi";
                }
            }
        }
        int idx = -1;
        for (RestartTimeline.Occurrence o : occ) {
            idx++;
            String time = o.when().atZone(zone).format(CLOCK);
            double xpos = RestartTimeline.minuteOfDay(o.when(), zone) / 14.4;
            String lane = lanes[idx];
            String cls = "rs-dot" + lane + (xpos > 80 && lane.isEmpty() ? " flip" : "") + (o.next() ? " next" : "") + (o.skipped() ? " skip" : "") + (o.past() ? " past" : "") + (o.entry().kind() == RestartSchedule.Kind.ONCE ? " once" : "");
            String tip = time + " \u00b7 " + RestartSchedule.describe(o.entry()) + (o.entry().label().isBlank() ? "" : " \u00b7 " + o.entry().label())
                    + (o.skipped() ? " (skipped)" : "");
            int minute = RestartTimeline.minuteOfDay(o.when(), zone);
            dots.append("<span class=\"").append(cls).append("\" style=\"--x:").append(String.format(Locale.ROOT, "%.2f", minute / 14.4)).append("\" title=\"")
                    .append(M3.esc(tip)).append("\" tabindex=\"0\"><b>").append(time).append("</b></span>");
            pills.append("<span class=\"ops-pill").append(o.skipped() ? " skip" : "").append("\" title=\"").append(M3.esc(RestartSchedule.describe(o.entry()))).append("\">").append(time).append("</span>");
        }
        String now_ = "";
        if (d.today()) {
            now_ = "<span class=\"rs-now\" style=\"--x:" + String.format(Locale.ROOT, "%.2f", RestartTimeline.minuteOfDay(Instant.ofEpochMilli(now), zone) / 14.4) + "\" title=\"Now\"></span>";
        }
        boolean weekend = date.getDayOfWeek() == DayOfWeek.SATURDAY || date.getDayOfWeek() == DayOfWeek.SUNDAY;
        return "<div class=\"rs-day" + (d.today() ? " today" : "") + (weekend ? " weekend" : "") + (d.occurrences().isEmpty() ? " idle" : "") + "\"><div class=\"rs-dn\"><b>"
                + (d.today() ? "Today" : date.getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.ENGLISH)) + "</b><small>" + DATE.format(date) + "</small></div>"
                + "<div class=\"rs-track\">" + now_ + dots + "</div><div class=\"rs-pills\">" + (pills.length() == 0 ? "<span class=\"rs-none\">&ndash;</span>" : pills) + "</div></div>";
    }

    // ------------------------------------------------------------------ schedules

    private static String schedulesCard(Model m) {
        RestartEngine.Status s = m.status();
        List<RestartSchedule.Entry> entries = s.schedules();
        StringBuilder b = new StringBuilder();
        if (entries.isEmpty()) {
            b.append(OpsUi.empty("event_repeat", "No schedules", m.admin() ? "Add one below." : "Only the main admin can add schedules.", null));
        } else {
            b.append("<div class=\"ops-list\">");
            for (RestartSchedule.Entry e : entries) {
                b.append(scheduleRow(e, m.admin()));
            }
            b.append("</div>");
        }
        if (m.admin()) {
            b.append(addForms(m));
        }
        return "<span id=\"rs-schedules\"></span>" + OpsUi.card("event_repeat", "Schedules", M3.chip(entries.size() + (entries.size() == 1 ? " schedule" : " schedules"), "neutral"), b.toString());
    }

    private static String scheduleRow(RestartSchedule.Entry e, boolean admin) {
        boolean once = e.kind() == RestartSchedule.Kind.ONCE;
        StringBuilder when = new StringBuilder("<div class=\"rs-when\">");
        if (once) {
            when.append("<span class=\"ops-pill\">").append(M3.esc(e.at() == null ? "?" : e.at().format(DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.ROOT)))).append("</span>")
                    .append("<span class=\"ops-pill\">").append(M3.esc(e.at() == null ? "" : e.at().format(CLOCK))).append("</span>");
        } else {
            when.append("<span class=\"rs-wd\" aria-label=\"").append(M3.esc(e.days().isEmpty() ? "Every day" : RestartSchedule.describe(e))).append("\">");
            for (int i = 0; i < 7; i++) {
                boolean lit = e.days().isEmpty() || e.days().contains(DayOfWeek.of(i + 1));
                when.append("<i class=\"").append(lit ? "on" : "").append("\">").append(DAY_LETTERS[i].charAt(0)).append("</i>");
            }
            when.append("</span>");
            for (var t : e.times()) {
                when.append("<span class=\"ops-pill").append(e.enabled() ? "" : " off").append("\">").append(t.format(CLOCK)).append("</span>");
            }
        }
        when.append("</div>");
        StringBuilder trailing = new StringBuilder();
        if (admin) {
            trailing.append("<form action=\"").append(PAGE).append("/toggle\" method=\"post\" class=\"ops-inline\">").append(M3.hidden("id", e.id())).append(M3.hidden("enabled", e.enabled() ? "0" : "1"))
                    .append(M3.switchButton(e.enabled(), (e.enabled() ? "Switch off" : "Switch on") + ": " + RestartSchedule.describe(e), "data-m3-nobusy title=\"" + (e.enabled() ? "Switch off" : "Switch on") + "\"", true)).append("</form>")
                    .append("<form action=\"").append(PAGE).append("/remove\" method=\"post\" class=\"ops-inline\">").append(M3.hidden("id", e.id()))
                    .append("<button type=\"submit\" class=\"ops-iconbtn danger\" aria-label=\"Delete\" title=\"Delete\" ").append(M3.confirm("delete", "Delete this schedule?", RestartSchedule.describe(e), "Delete", true))
                    .append("><span class=\"material-symbols-rounded\">delete</span></button></form>");
        } else {
            trailing.append(M3.chip(e.enabled() ? "On" : "Off", e.enabled() ? "ok" : "neutral"));
        }
        return "<div class=\"ops-li rs-sched" + (e.enabled() ? "" : " off") + "\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">" + (once ? "event" : "event_repeat") + "</span><div class=\"ops-li-b\">"
                + when + (e.label().isBlank() ? "" : "<div class=\"ops-li-s\">" + M3.esc(e.label()) + "</div>") + "</div><div class=\"ops-li-x\">" + trailing + "</div></div>";
    }

    private static String addForms(Model m) {
        StringBuilder days = new StringBuilder("<div class=\"ops-days\" data-ops-days=\"days\" role=\"group\" aria-label=\"Days\">");
        for (int i = 0; i < 7; i++) {
            days.append("<button type=\"button\" class=\"ops-day\" data-d=\"").append(DAYS[i]).append("\" aria-pressed=\"true\">").append(DAY_LETTERS[i]).append("</button>");
        }
        days.append("</div>");
        String daily = "<form action=\"" + PAGE + "/add\" method=\"post\" class=\"ops-form\">" + M3.hidden("type", "daily")
                + "<div style=\"font-weight:650\">Add a daily schedule</div>"
                + OpsUi.field("Times (for example 04:00, 16:30)", "<input name=\"times\" autocomplete=\"off\" required placeholder=\"04:00\">")
                + "<input type=\"hidden\" name=\"days\" value=\"\"><div class=\"ops-note\">Days (none selected = every day; all seven = every day)</div>" + days
                + OpsUi.field("Note (optional)", "<input name=\"label\" maxlength=\"40\" autocomplete=\"off\">")
                + "<div>" + M3.button("filled", "add", "Add daily schedule", null) + "</div></form>";
        String once = "<form action=\"" + PAGE + "/add\" method=\"post\" class=\"ops-form\">" + M3.hidden("type", "once")
                + "<div style=\"font-weight:650\">Add a one-off restart</div>"
                + "<div data-ops-dt-box hidden>" + OpsUi.field("Date and time", "<input type=\"datetime-local\" data-ops-dt=\"at\">") + "</div>"
                + "<div data-ops-dt-fallback>" + OpsUi.field("Date and time (2026-11-01 04:00)", "<input name=\"at\" autocomplete=\"off\" placeholder=\"2026-11-01 04:00\">") + "</div>"
                + OpsUi.field("Note (optional)", "<input name=\"label\" maxlength=\"40\" autocomplete=\"off\">")
                + "<div>" + M3.button("filled", "add", "Add one-off restart", null) + "</div></form>";
        return "<div id=\"rs-add\" class=\"rs-add\">" + OpsUi.tabs("rs-add", new String[][] {{"daily", "event_repeat", "Daily or weekly"}, {"once", "event", "One-off"}}, "daily", false)
                + OpsUi.panel("rs-add", "daily", true, daily) + OpsUi.panel("rs-add", "once", false, once) + "</div>";
    }

    // ------------------------------------------------------------------ the countdown tool

    private static String toolCard(Model m) {
        RestartEngine.Status s = m.status();
        RestartEngine.Settings set = m.settings();
        boolean busy = s.phase() != RestartEngine.Phase.IDLE;
        StringBuilder presets = new StringBuilder("<div class=\"ops-chips\" role=\"group\" aria-label=\"Countdown presets\">");
        int[][] list = {{0, 0}, {30, 0}, {60, 0}, {300, 0}, {600, 0}};
        String[] names = {"At once", "30 s", "1 min", "5 min", "10 min"};
        for (int i = 0; i < list.length; i++) {
            presets.append("<button type=\"button\" class=\"ops-pick\" data-ops-fill=\"seconds\" data-v=\"").append(list[i][0]).append("\" aria-pressed=\"")
                    .append(list[i][0] == set.nowSeconds()).append("\">").append(names[i]).append("</button>");
        }
        presets.append("</div>");
        String form = "<form action=\"" + PAGE + "/now\" method=\"post\" class=\"ops-form rs-tool\" data-rs-tool data-marks=\"" + M3.esc(Countdown.formatMarks(set.marks())) + "\" data-msg=\""
                + M3.esc(set.message()) + "\" data-title-below=\"" + set.titleBelow() + "\">"
                + "<div class=\"ops-sub\">Warns the players with the same messages as a scheduled restart, then restarts the server through the panel's restart function. The guardrails of the Intelligence page apply.</div>"
                + "<div class=\"rs-dial\"><div class=\"rs-dial-n\" data-rs-big>" + set.nowSeconds() + "</div><div class=\"rs-dial-u\">seconds</div></div>" + presets
                + OpsUi.field("Countdown in seconds (0 = at once)", "<input name=\"seconds\" inputmode=\"numeric\" pattern=\"[0-9]*\" value=\"" + set.nowSeconds() + "\">")
                + "<div class=\"rs-preview\" data-rs-preview aria-live=\"polite\"></div>"
                + OpsUi.field("Reason (audit log)", "<input name=\"reason\" maxlength=\"200\" autocomplete=\"off\">")
                + "<div>" + M3.button("filled", "restart_alt", "Start the countdown", busy ? "disabled" : M3.confirm("restart_alt", "Restart the server?",
                        "Players are warned, then the server restarts.", "Start the countdown", true)) + "</div></form>";
        return OpsUi.card("play_circle", "Restart with a countdown", busy ? M3.chip("Running", "warn") : null, form);
    }

    // ------------------------------------------------------------------ quiet window

    private static String windowCard(Model m) {
        StringBuilder b = new StringBuilder();
        b.append("<div class=\"ops-sub\">The Intelligence page learns the quietest hour from the last sixty days of player joins. You can use it as the restart time here.</div>");
        Optional<RestartPlatform.QuietWindow> window = m.window();
        if (window.isPresent() && window.get().confidence() > 0 && !"UNKNOWN".equalsIgnoreCase(window.get().day())) {
            RestartPlatform.QuietWindow w = window.get();
            String day = w.day().substring(0, 1) + w.day().substring(1).toLowerCase(Locale.ROOT);
            String time = String.format(Locale.ROOT, "%02d:00", w.hour());
            StringBuilder trailing = new StringBuilder();
            if (m.admin()) {
                trailing.append("<form action=\"").append(PAGE).append("/add\" method=\"post\" class=\"ops-inline\">").append(M3.hidden("type", "daily"))
                        .append(M3.hidden("times", time)).append(M3.hidden("days", day.toLowerCase(Locale.ROOT).substring(0, 3)))
                        .append(M3.hidden("label", "Quiet window")).append(M3.button("tonal", "add", "Use as a weekly schedule", null)).append("</form>");
            }
            b.append("<div class=\"rs-quiet\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">bedtime</span><div><div class=\"rs-quiet-t\">Quietest time: ").append(M3.esc(day)).append(" around ").append(M3.esc(time))
                    .append("</div><div class=\"ops-li-s\">").append(M3.esc(w.message())).append("</div></div></div>").append(trailing);
        } else {
            b.append(OpsUi.li("bedtime", "No quiet window known yet", window.map(w -> M3.esc(w.message())).orElse("The Intelligence page needs more player sessions."), null));
        }
        b.append("<div>").append(M3.linkButton("outline", "open_in_new", "Open Intelligence", "/intelligence", null)).append("</div>");
        return OpsUi.card("bedtime", "Maintenance window", null, b.toString());
    }

    // ------------------------------------------------------------------ settings

    private static String settingsCard(Model m) {
        RestartEngine.Settings set = m.settings();
        boolean admin = m.admin();
        String dis = admin ? "" : " disabled";
        StringBuilder f = new StringBuilder();
        if (!admin) {
            f.append("<div class=\"ops-sub\">Only the main admin can change these settings.</div>");
        }
        f.append("<form action=\"").append(PAGE).append("/settings\" method=\"post\" class=\"ops-form\">");
        f.append(OpsUi.details("event_repeat", "Scheduled restarts", set.enabled() ? "On, times in " + M3.esc(m.status().zone().toString()) : "Off", true,
                OpsUi.check("enabled", set.enabled(), !admin, "Run the scheduled restarts", null)
                        + OpsUi.field("Time zone (empty = the server's zone, for example Europe/Berlin)", "<input name=\"timezone\" maxlength=\"64\" value=\"" + M3.esc(m.zoneRaw()) + "\"" + dis + ">")));
        f.append(OpsUi.details("campaign", "What players read", "Warnings " + M3.esc(Countdown.formatMarks(set.marks())), false,
                OpsUi.field("Warnings before the restart (for example 10m,5m,1m,30s,10s,5s)", "<input name=\"marks\" maxlength=\"120\" value=\"" + M3.esc(Countdown.formatMarks(set.marks())) + "\"" + dis + ">")
                        + OpsUi.field("Warning text ({time} is replaced; & colour codes work)", "<input name=\"message\" maxlength=\"200\" value=\"" + M3.esc(set.message()) + "\"" + dis + ">")
                        + "<div class=\"rs-chat\" aria-label=\"Preview\"><span class=\"rs-chat-l\" data-ops-mc=\"[name=message]\" data-ops-sub=\"{}\"></span></div>"
                        + OpsUi.field("Also show a title at or below (seconds)", "<input name=\"title_below\" inputmode=\"numeric\" value=\"" + set.titleBelow() + "\"" + dis + ">")
                        + OpsUi.field("Countdown of the manual restart (seconds)", "<input name=\"now_seconds\" inputmode=\"numeric\" value=\"" + set.nowSeconds() + "\"" + dis + ">")));
        f.append(OpsUi.details("hourglass_top", "Wait for a quiet moment", set.quietEnabled() ? "On, up to " + set.quietMaxPlayers() + " players, " + set.quietMaxWaitMinutes() + " min" : "Off", false,
                OpsUi.check("quiet", set.quietEnabled(), !admin, "Wait for a quiet moment before a scheduled restart", null)
                        + OpsUi.field("Quiet means at most this many players online", "<input name=\"quiet_players\" inputmode=\"numeric\" value=\"" + set.quietMaxPlayers() + "\"" + dis + ">")
                        + OpsUi.field("Wait at most this many minutes, then restart anyway", "<input name=\"quiet_wait\" inputmode=\"numeric\" value=\"" + set.quietMaxWaitMinutes() + "\"" + dis + ">")));
        if (admin) {
            f.append("<div>").append(M3.button("filled", "save", "Save settings", null)).append("</div>");
        }
        f.append("</form>");
        return "<div id=\"rs-settings\">" + OpsUi.card("tune", "Settings", null, f.toString()) + "</div>";
    }

    static String clean(String s, int max) {
        return PropsFile.clean(s, max);
    }

    static List<String> texts() {
        List<String> t = new ArrayList<>();
        t.addAll(List.of("This week", "Nothing planned this week", "Add a daily or one-off schedule and its restarts appear here, day by day.",
                "None of the schedules has a restart in the next seven days.", "Scheduled restarts are switched off, so the week stays empty.", "Add a schedule",
                "Next", "Planned", "One-off", "Skipped", "Earlier today", "Today", "Now", "restart", "restarts", "Schedules are off",
                "Daily or weekly", "Days (none selected = every day; all seven = every day)", "Date and time", "Countdown presets", "At once", "seconds",
                "Scheduled restarts on", "Scheduled restarts off", "Next restart (the one before it is skipped)", "Restart countdown (started by ...)", "Scheduled restart countdown",
                "Restarting now", "Next 7 days", "Warnings", "Running", "What players read", "Wait for a quiet moment", "Scheduled restarts", "On", "Off",
                "Add a schedule below. ", "Scheduled restarts are switched off. ", "Preview", "Players will read", "Players see a title as well", "at once"));
        return t;
    }
}
