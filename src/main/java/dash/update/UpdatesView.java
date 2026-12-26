package dash.update;

import dash.feature.FeatureHost;
import dash.ops.OpsUi;
import dash.update.UpdateJob.State;
import dash.update.UpdateModels.Discovery;
import dash.update.UpdateModels.RemoteVersion;
import dash.update.UpdateModels.Row;
import dash.update.UpdateModels.Source;
import dash.update.UpdateModels.Status;
import dash.web.M3;
import dash.web.adp.AdpUi;

import java.math.BigInteger;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The page of the update manager: an answer first (how many updates are ready and the one thing to press), then what is on
 * its way, then the updates sorted by how much thought they need, and two more tabs for the history and the settings. Only
 * markup: every action is a form that posts to a route of {@link PluginUpdatesModule}. Names, versions and changelogs come
 * from outside and are always escaped. The look lives in {@code web/adm/ops-updates.css}. Platform free.
 */
final class UpdatesView {
    private static final String PAGE = PluginUpdatesModule.PAGE;
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC);
    private static final long FAILED_SHOWN_MILLIS = 7 * 86_400_000L;
    private static final int FLEET_MAX = 60;

    /** How much an update changes, read from the two version numbers. */
    enum Jump { FIX, FEATURE, MAJOR, TEST }

    private final UpdateService s;
    private final FeatureHost host;
    private final long now;
    private final boolean write;
    private final boolean restart;
    private final boolean trial;
    private final String minecraft;
    private final Discovery d;
    private final UpdateSettings settings;

    /** The newest job of each plugin (lower case name) that still needs attention. */
    private final Map<String, UpdateJob> open = new LinkedHashMap<>();
    private final List<UpdateJob> past = new ArrayList<>();
    private final List<Row> safe = new ArrayList<>();
    private final List<Row> look = new ArrayList<>();
    private final List<Row> unfit = new ArrayList<>();
    private final List<Row> current = new ArrayList<>();
    private final List<Row> unknown = new ArrayList<>();
    private final List<Row> failed = new ArrayList<>();

    UpdatesView(UpdateService s, FeatureHost host, long now, boolean write, boolean restart, String minecraft) {
        this.s = s;
        this.host = host;
        this.now = now;
        this.write = write;
        this.restart = restart;
        this.trial = s.trialAvailable();
        this.minecraft = minecraft == null ? "" : minecraft;
        this.d = s.discovery();
        this.settings = UpdateSettings.read(host);
        Set<String> seen = new HashSet<>();
        for (UpdateJob j : s.store().list()) {
            boolean newest = seen.add(j.plugin().toLowerCase(Locale.ROOT));
            boolean active = !j.state().finished() && (j.state() != State.TRIAL_PASSED || newest);
            boolean failedNow = newest && j.state() == State.TRIAL_FAILED && now - j.updatedAt() < FAILED_SHOWN_MILLIS;
            if ((active || failedNow) && open.putIfAbsent(j.plugin().toLowerCase(Locale.ROOT), j) == null) {
                continue;
            }
            past.add(j);
        }
        if (d != null) {
            for (Row r : d.rows()) {
                sort(r);
            }
        }
        safe.sort(Comparator.comparing((Row r) -> jump(r) != Jump.FEATURE));
        look.sort(Comparator.comparing(UpdatesView::jump).reversed());
    }

    private void sort(Row r) {
        switch (r.status()) {
            case UPDATE -> {
                UpdateJob j = open.get(r.plugin().name().toLowerCase(Locale.ROOT));
                if (j != null && j.newVersion().equals(r.latest().versionNumber())) {
                    return; // shown as a card with its progress
                }
                if (!r.compatible()) {
                    unfit.add(r);
                } else if (jump(r) == Jump.MAJOR || jump(r) == Jump.TEST || r.denied() || blocked(r)) {
                    look.add(r);
                } else {
                    safe.add(r);
                }
            }
            case UP_TO_DATE, SELF -> current.add(r);
            case ERROR -> failed.add(r);
            default -> unknown.add(r);
        }
    }

    /** Another version of this plugin is still being installed or watched; the service refuses a second one. */
    private boolean blocked(Row r) {
        UpdateJob j = open.get(r.plugin().name().toLowerCase(Locale.ROOT));
        return j != null && !j.state().finished() && j.state() != State.TRIAL_PASSED;
    }

    static Jump jump(Row r) {
        RemoteVersion v = r.latest();
        if (!"release".equals(v.versionType())) {
            return Jump.TEST;
        }
        if (r.patchUpdate()) {
            return Jump.FIX;
        }
        List<BigInteger> a = VersionOrder.parse(r.currentVersion()).release();
        List<BigInteger> b = VersionOrder.parse(v.versionNumber()).release();
        if (a.isEmpty() || b.isEmpty()) {
            return Jump.FEATURE;
        }
        // A year in front (2025.1 after 2024.12) is a calendar, not a big change.
        if (!a.get(0).equals(b.get(0)) && b.get(0).compareTo(BigInteger.valueOf(1000)) < 0) {
            return Jump.MAJOR;
        }
        BigInteger x = a.size() > 1 ? a.get(1) : BigInteger.ZERO;
        BigInteger y = b.size() > 1 ? b.get(1) : BigInteger.ZERO;
        return a.get(0).equals(b.get(0)) && x.equals(y) ? Jump.FIX : Jump.FEATURE;
    }

    // ------------------------------------------------------------------ page

    String render(String flashHtml, String tab) {
        String active = "history".equals(tab) || (write && "settings".equals(tab)) ? tab : "updates";
        StringBuilder b = new StringBuilder("<div class=\"upd\" data-state=\"").append(PAGE).append("/state\" data-sig=\"")
                .append(M3.esc(s.stateSignature())).append("\"").append(s.busy() ? " data-busy" : "").append('>');
        b.append(flashHtml);
        List<String[]> tabs = new ArrayList<>();
        tabs.add(new String[]{"updates", "system_update_alt", "Updates"});
        tabs.add(new String[]{"history", "history", "History"});
        if (write) {
            tabs.add(new String[]{"settings", "tune", "Settings"});
        }
        b.append(OpsUi.tabs("upd", tabs.toArray(new String[0][]), active, false));
        b.append(OpsUi.panel("upd", "updates", active.equals("updates"), hero() + "<div class=\"upd-lanes\">" + openLane() + lanes() + "</div>"));
        b.append(OpsUi.panel("upd", "history", active.equals("history"), "<div class=\"upd-past\">" + history() + archive() + "</div>"));
        if (write) {
            b.append(OpsUi.panel("upd", "settings", active.equals("settings"), settings()));
        }
        return b.append("</div>").toString();
    }

    // ------------------------------------------------------------------ the answer

    private String hero() {
        int running = count(State.TRIAL_RUNNING);
        int waiting = (int) open.values().stream().filter(j -> j.state() == State.APPLY_ARMED || j.state() == State.ROLLBACK_ARMED).count();
        List<UpdateJob> passed = open.values().stream().filter(j -> j.state() == State.TRIAL_PASSED).toList();
        int watching = count(State.WATCHING);
        int ready = safe.size() + look.size();
        String tone;
        String title;
        String sub;
        StringBuilder act = new StringBuilder();
        boolean explain = false;
        if (running > 0) {
            tone = "tertiary";
            title = trial ? (running == 1 ? "Testing 1 update" : "Testing " + running + " updates") : (running == 1 ? "Preparing 1 update" : "Preparing " + running + " updates");
            sub = trial ? "A copy of your server starts with the new versions. That takes a minute or two, and your players notice nothing."
                    : "The files are downloaded and checked. Your server keeps running as it is.";
            act.append("<div class=\"upd-wave\" role=\"progressbar\" aria-label=\"").append(title).append("\"><i></i></div>");
        } else if (!passed.isEmpty()) {
            tone = "ok";
            title = trial ? (passed.size() == 1 ? "1 update passed its test" : passed.size() + " updates passed their test")
                    : (passed.size() == 1 ? "1 update is downloaded" : passed.size() + " updates are downloaded");
            sub = "Nothing on your server has changed yet. Install now, or let the next restart do it.";
            if (write && passed.size() > 1) {
                act.append("<button type=\"button\" class=\"upd-main\" data-upd-all=\"").append(M3.esc(String.join(",", passed.stream().map(UpdateJob::id).toList()))).append("\" ")
                        .append(M3.confirm("download", "Install all at the next restart?", "The old version and the settings of each one are saved first. The new files are put in place when the server stops next time.", "Install", false))
                        .append("><span class=\"material-symbols-rounded\" aria-hidden=\"true\">download</span>Install all at the next restart</button>");
            } else if (write) {
                act.append("<button type=\"button\" class=\"upd-main\" data-ops-open=\"upd-open\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">arrow_downward</span>Choose when to install</button>");
            }
        } else if (waiting > 0) {
            tone = "primary";
            title = "Waiting for a restart";
            sub = waiting == 1 ? "1 change is prepared and takes effect when the server restarts." : waiting + " changes are prepared and take effect when the server restarts.";
            if (restart) {
                act.append("<button type=\"button\" class=\"upd-main\" data-upd-restart><span class=\"material-symbols-rounded\" aria-hidden=\"true\">restart_alt</span>Restart the server</button>");
            }
        } else if (d == null && watching == 0) {
            tone = "neutral";
            title = "Not checked yet";
            sub = s.store().lastCheckAt() > 0 ? "The server has started since the last check, so this list is empty. Check again to fill it."
                    : dash.web.Words.pick("Dash can look up every installed plugin and tell you what is new. Nothing is changed.", "Dash can look up every installed mod and tell you what is new. Nothing is changed.");
            explain = true;
        } else if (d != null && !d.error().isEmpty() && ready == 0) {
            tone = "warn";
            title = "The check did not work";
            sub = "Nothing was changed. Your server probably could not reach the internet for a moment. Try again in a few minutes.";
        } else if (ready > 0) {
            tone = "primary";
            title = ready == 1 ? "1 update is ready" : ready + " updates are ready";
            sub = look.isEmpty() ? (ready == 1 ? "It is a normal release and fits this server." : "All of them are normal releases and fit this server.")
                    : safe.isEmpty() ? (ready == 1 ? "Read what is new before you install it." : "Read what is new before you install them.")
                    : safe.size() + (safe.size() == 1 ? " looks safe. " : " look safe. ") + look.size() + (look.size() == 1 ? " needs a closer look first." : " need a closer look first.");
            explain = true;
            if (write && !safe.isEmpty()) {
                act.append(safeForm());
            }
        } else {
            tone = "ok";
            title = watching > 0 ? "Installed and being watched" : "Everything is up to date";
            sub = watching > 0 ? "If something goes wrong in the first minutes, the old version comes back by itself."
                    : !unfit.isEmpty() ? (unfit.size() == 1 ? "1 newer version exists, but it is not made for this server." : unfit.size() + " newer versions exist, but they are not made for this server.")
                    : dash.web.Words.pick("There is no newer version for any plugin that Dash can look up.", "There is no newer version for any mod that Dash can look up.");
        }
        boolean only = d == null && act.isEmpty();
        if (write) {
            act.append("<form action=\"" + PAGE + "/check\" method=\"post\" class=\"ops-inline\" data-upd-check><button type=\"submit\" class=\"").append(only ? "upd-main" : "upd-second")
                    .append("\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">refresh</span>").append(d == null ? "Check for updates" : "Check again").append("</button></form>");
        }
        StringBuilder meta = new StringBuilder();
        meta.append(fact(trial ? "science" : "verified_user", trial ? "Tested before installed" : "Verified download"));
        if (d != null) {
            meta.append(fact("schedule", "Checked " + AdpUi.ago(d.checkedAt(), now)));
        }
        long next = settings.checkIntervalHours() <= 0 ? 0 : s.store().lastCheckAt() + settings.checkIntervalHours() * 3_600_000L;
        meta.append(fact(next == 0 ? "event_busy" : "event_repeat", next == 0 ? "Automatic checks are off"
                : next - now < 3_600_000L ? "Next check within the hour" : "Next check in " + (next - now) / 3_600_000L + " h"));
        StringBuilder b = new StringBuilder("<section class=\"upd-hero\" data-tone=\"").append(tone).append("\"><div class=\"upd-hero-top\"><div class=\"upd-hero-text\" role=\"status\">");
        b.append("<h1 data-upd-title>").append(title).append("</h1><p data-upd-sub>").append(sub).append("</p>");
        b.append("<div class=\"upd-acts\">").append(act).append("</div><div class=\"upd-meta\">").append(meta).append("</div>");
        b.append("</div>").append(fleet()).append("</div>");
        return b.append(explain ? explain() : "").append("</section>").toString();
    }

    private int count(State state) {
        return (int) open.values().stream().filter(j -> j.state() == state).count();
    }

    private static String fact(String icon, String text) {
        return "<span><span class=\"material-symbols-rounded\" aria-hidden=\"true\">" + icon + "</span>" + M3.esc(text) + "</span>";
    }

    /** The one main action: every update that looks safe, through the same route as a selection by hand. */
    private String safeForm() {
        StringBuilder f = new StringBuilder("<form action=\"" + PAGE + (trial ? "/trial" : "/install") + "\" method=\"post\" class=\"upd-go\">");
        int n = 0;
        for (Row r : safe) {
            if (n++ < 40) {
                f.append(M3.hidden("pick." + r.plugin().name(), "1"));
            }
        }
        String label = trial ? (n == 1 ? "Test the safe update" : "Test the " + n + " safe updates") : (n == 1 ? "Install the safe update" : "Install the " + n + " safe updates");
        f.append("<button type=\"submit\" class=\"upd-main\" ").append(trial ? "" : M3.confirm("download", "Install without a test?", PluginUpdatesModule.NO_TRIAL_CONFIRM, "Install", false))
                .append("><span class=\"material-symbols-rounded\" aria-hidden=\"true\">").append(trial ? "science" : "download").append("</span>").append(label).append("</button>");
        if (!trial) {
            f.append(OpsUi.check("restart_direct", false, false, "Restart the server right after", null));
        }
        return f.append("</form>").toString();
    }

    /** What happens after the button, in four short steps. */
    private String explain() {
        String minutes = String.valueOf(settings.watchMinutes());
        String[][] steps = trial ? new String[][]{
                {"science", "Test", "A copy of your server starts with the new versions. Your players notice nothing."},
                {"touch_app", "You decide", "If the test goes well, you choose when to install."},
                {"restart_alt", "Restart", "Old versions and settings are saved, then the new files are loaded."},
                {"verified_user", "Watch", "Dash watches for " + minutes + " min and brings the old version back if something breaks."}}
                : new String[][]{
                {"fact_check", "Download", "Every file is compared with the checksum its publisher gave."},
                {"inventory_2", "Save", "The old version and its settings are kept, so you can go back."},
                {"restart_alt", "Restart", "The new files are put in place when the server stops."},
                {"verified_user", "Watch", "Dash watches for " + minutes + " min and brings the old version back if something breaks."}};
        StringBuilder b = new StringBuilder("<ol class=\"upd-how\">");
        for (String[] st : steps) {
            b.append("<li><span class=\"material-symbols-rounded\" aria-hidden=\"true\">").append(st[0]).append("</span><div><b>").append(st[1]).append("</b><span>").append(st[2]).append("</span></div></li>");
        }
        return b.append("</ol>").toString();
    }

    // ------------------------------------------------------------------ the picture: one shape per installed plugin

    private String fleet() {
        if (d == null || d.rows().isEmpty()) {
            return "<div class=\"upd-fleet empty\" aria-hidden=\"true\">" + M3.shapeSvg(1, 150, "var(--h-acc)", "") + "<span class=\"material-symbols-rounded\">travel_explore</span></div>";
        }
        StringBuilder b = new StringBuilder("<div class=\"upd-fleet\" style=\"--sz:" + (d.rows().size() <= 16 ? 60 : d.rows().size() <= 32 ? 50 : 40) + "px\"><div class=\"upd-shapes\">");
        int shown = 0;
        int bad = count(State.TRIAL_FAILED);
        int busy = open.size() - bad;
        for (UpdateJob j : open.values()) {
            if (shown++ < FLEET_MAX) {
                b.append(shape(j.plugin(), j.state() == State.TRIAL_FAILED ? "bad" : "busy", j.state() == State.TRIAL_FAILED ? "upd-bad" : "upd-open", j.plugin() + " " + j.oldVersion()));
            }
        }
        for (List<Row> group : List.of(safe, look, unfit, failed, current, unknown)) {
            String kind = group == safe ? "ready" : group == look ? "look" : group == current ? "ok" : "none";
            for (Row r : group) {
                if (shown++ < FLEET_MAX) {
                    boolean link = group == safe || group == look;
                    b.append(shape(r.plugin().name(), kind, link ? anchor(r) : null, r.plugin().name() + " " + r.currentVersion()));
                }
            }
        }
        if (shown > FLEET_MAX) {
            b.append("<span class=\"upd-shape more\">+").append(shown - FLEET_MAX).append("</span>");
        }
        b.append("</div><div class=\"upd-legend\">");
        legend(b, "busy", busy, "on the way");
        legend(b, "bad", bad, "did not work");
        legend(b, "ready", safe.size(), "look safe");
        legend(b, "look", look.size(), "need a look");
        legend(b, "ok", current.size(), "up to date");
        legend(b, "none", unfit.size() + unknown.size(), "cannot be updated here");
        legend(b, "none", failed.size(), "could not be checked");
        return b.append("</div></div>").toString();
    }

    private static void legend(StringBuilder b, String kind, int n, String text) {
        if (n > 0) {
            b.append("<span data-k=\"").append(kind).append("\"><i></i><b>").append(n).append("</b> <span>").append(text).append("</span></span>");
        }
    }

    private static String shape(String name, String kind, String target, String title) {
        String inner = M3.shapeSvg(M3.indexFor(name) % 5, 44, "var(--s-bg)", "") + "<b data-i18n-skip translate=\"no\">" + M3.esc(letters(name)) + "</b>";
        String tip = " title=\"" + M3.esc(title) + "\"";
        return target == null ? "<span class=\"upd-shape\" data-k=\"" + kind + "\"" + tip + ">" + inner + "</span>"
                : "<button type=\"button\" class=\"upd-shape\" data-k=\"" + kind + "\" data-ops-open=\"" + M3.esc(target) + "\" aria-label=\"" + M3.esc(title) + "\"" + tip + ">" + inner + "</button>";
    }

    private static String face(String name, String kind) {
        return "<span class=\"upd-face\" data-k=\"" + kind + "\" aria-hidden=\"true\">" + M3.shapeSvg(M3.indexFor(name) % 5, 52, "var(--s-bg)", "")
                + "<b data-i18n-skip translate=\"no\">" + M3.esc(letters(name)) + "</b></span>";
    }

    /** Two letters for a name: the capitals of "HarborClaims", else the first two letters. */
    static String letters(String name) {
        int[] cp = (name == null ? "" : name).codePoints().filter(Character::isLetterOrDigit).toArray();
        if (cp.length == 0) {
            return "?";
        }
        int second = cp.length > 1 ? cp[1] : -1;
        for (int i = 1; i < cp.length; i++) {
            if (Character.isUpperCase(cp[i]) && Character.isLowerCase(cp[i - 1])) {
                second = cp[i];
                break;
            }
        }
        StringBuilder b = new StringBuilder().appendCodePoint(Character.toUpperCase(cp[0]));
        return second < 0 ? b.toString() : b.appendCodePoint(second).toString();
    }

    private static String anchor(Row r) {
        return "u-" + Integer.toHexString(r.plugin().name().hashCode());
    }

    // ------------------------------------------------------------------ what is on its way

    private static String lane(String id, String tone, String icon, String title, String text, String body) {
        return "<section class=\"upd-lane\"" + (id == null ? "" : " id=\"" + id + "\"") + " data-tone=\"" + tone + "\"><header><span class=\"material-symbols-rounded\" aria-hidden=\"true\">" + icon
                + "</span><div><h2>" + title + "</h2><p>" + text + "</p></div></header><div class=\"upd-rows\">" + body + "</div></section>";
    }

    private String openLane() {
        StringBuilder going = new StringBuilder();
        StringBuilder bad = new StringBuilder();
        for (UpdateJob j : open.values()) {
            (j.state() == State.TRIAL_FAILED ? bad : going).append(jobCard(j));
        }
        return (going.isEmpty() ? "" : lane("upd-open", "busy", "conversion_path", "On the way", "Updates you have started. This page keeps itself up to date.", going.toString()))
                + (bad.isEmpty() ? "" : lane("upd-bad", "bad", "report", "Did not work", "Nothing of these was installed. Your server is unchanged.", bad.toString()));
    }

    private String jobCard(UpdateJob j) {
        State st = j.state();
        String[] track = switch (st) {
            case TRIAL_RUNNING -> new String[]{"active", "todo", "todo", "todo"};
            case TRIAL_PASSED -> new String[]{"done", "active", "todo", "todo"};
            case TRIAL_FAILED -> new String[]{"fail", "todo", "todo", "todo"};
            case APPLY_ARMED -> new String[]{j.overridden() ? "fail" : "done", "done", "active", "todo"};
            case WATCHING -> new String[]{j.overridden() ? "fail" : "done", "done", "done", "active"};
            default -> new String[]{"done", "done", "done", "fail"};
        };
        String[] names = {trial ? "Test" : "Download", "Install", "Restart", "Watch"};
        String[] icons = {trial ? "science" : "fact_check", "download_done", "restart_alt", "verified_user"};
        StringBuilder steps = new StringBuilder("<ol class=\"upd-track\">");
        for (int i = 0; i < 4; i++) {
            boolean skipped = i == 0 && trial && j.trialSkipped();
            String state = skipped ? "skip" : track[i];
            steps.append("<li data-s=\"").append(state).append("\"").append("active".equals(state) ? " aria-current=\"step\"" : "").append("><span class=\"material-symbols-rounded\" aria-hidden=\"true\">")
                    .append("done".equals(state) ? "check" : "fail".equals(state) ? "close" : skipped ? "remove" : icons[i]).append("</span><b>").append(names[i]).append("</b></li>");
        }
        steps.append("</ol>");
        String kind = st == State.TRIAL_FAILED || st == State.ROLLBACK_ARMED ? "bad" : st == State.TRIAL_PASSED ? "ok" : "busy";
        StringBuilder b = new StringBuilder("<article class=\"upd-job\" data-k=\"" + kind + "\"><div class=\"upd-job-top\">");
        b.append(face(j.plugin(), kind)).append("<div class=\"upd-name\"><h3 data-i18n-skip translate=\"no\">").append(M3.esc(j.plugin())).append("</h3>")
                .append(versions(j.oldVersion(), j.newVersion())).append("</div>").append(steps).append("</div>");
        b.append("<div class=\"upd-job-mid\"><div class=\"upd-job-say\">").append(say(j)).append("</div>").append(jobActions(j, true)).append("</div>");
        if (st == State.WATCHING && j.watchUntil() > j.watchStart()) {
            b.append("<div class=\"upd-watch\" data-from=\"").append(j.watchStart()).append("\" data-to=\"").append(j.watchUntil()).append("\">")
                    .append(OpsUi.bar(100.0 * (now - j.watchStart()) / (j.watchUntil() - j.watchStart()), null, false)).append("<span>")
                    .append(OpsUi.count(j.watchUntil(), "clock", "Almost done")).append("</span></div>");
        }
        b.append(result(j, st == State.TRIAL_FAILED)).append(override(j));
        return b.append("</article>").toString();
    }

    /** One sentence that says where the update stands and what the reader can do. */
    private String say(UpdateJob j) {
        String text = switch (j.state()) {
            case TRIAL_RUNNING -> trial ? "A copy of your server is starting with this version." : "The file is being downloaded and checked.";
            case TRIAL_PASSED -> j.trialSkipped() ? "The download was checked. It is ready to install." : "The test went well. Install it when it suits you.";
            case TRIAL_FAILED -> trial && j.summary().startsWith("The trial could not run") ? "The test could not run. Nothing was installed and your server runs the old version."
                    : trial && !j.summary().startsWith("The update could not be prepared") ? "The test found a problem. Nothing was installed and your server runs the old version." : "The download did not work. Nothing was installed and your server runs the old version.";
            case APPLY_ARMED -> j.swapDone() ? "Installed, waiting for the server to start." : "Installed when the server stops next time.";
            case WATCHING -> "It runs on your server now. Dash watches the first minutes and goes back by itself if it breaks.";
            case CONFIRMED -> "It ran without problems for the whole watch.";
            case ROLLBACK_ARMED -> "The old version comes back when the server stops next time.";
            case ROLLED_BACK -> "The old version and its settings were put back.";
            case CANCELLED -> "You stopped this update before anything was changed.";
        };
        StringBuilder b = new StringBuilder("<p>").append(text).append("</p>");
        if ((j.state() == State.ROLLBACK_ARMED || j.state() == State.ROLLED_BACK) && !j.rollbackReason().isBlank()) {
            b.append("<p class=\"why\"><b>").append(j.rollbackKind().equals("AUTO") ? "Dash decided this:" : "Reason:").append("</b> <span>").append(M3.esc(j.rollbackReason())).append("</span></p>");
        }
        if (j.overridden()) {
            b.append("<p class=\"why\">Installed although the test failed, by ").append(M3.esc(j.overrideBy())).append(".</p>");
        }
        if (j.trialSkipped()) {
            b.append("<p class=\"why\">").append(trial ? "Installed without a test boot (trusted source)." : "Not tested before it was installed.").append("</p>");
        }
        return b.toString();
    }

    /** The findings of the test: the summary, the console lines that decided it and what the new version changes. */
    private String result(UpdateJob j, boolean openIt) {
        if (j.summary().isEmpty() && j.evidence().isEmpty() && j.changes().isEmpty()) {
            return "";
        }
        StringBuilder b = new StringBuilder("<details class=\"upd-more\"").append(openIt ? " open" : "").append("><summary><span class=\"material-symbols-rounded chev\" aria-hidden=\"true\">expand_more</span><span>")
                .append(openIt ? "What went wrong" : "Result and changes").append("</span></summary><div class=\"upd-more-b\">");
        if (!j.summary().isEmpty()) {
            b.append("<p>").append(M3.esc(j.summary())).append("</p>");
        }
        if (!j.changes().isEmpty()) {
            b.append("<ul>");
            for (String line : j.changes()) {
                b.append("<li>").append(M3.esc(line)).append("</li>");
            }
            b.append("</ul>");
        }
        if (!j.evidence().isEmpty()) {
            b.append("<pre>");
            for (String line : j.evidence()) {
                b.append(M3.esc(line)).append('\n');
            }
            b.append("</pre>");
        }
        if (j.state() == State.TRIAL_PASSED && open.containsValue(j)) {
            b.append(againForm(j, "outline"));
        }
        return b.append("</div></details>").toString();
    }

    private String jobActions(UpdateJob j, boolean card) {
        State st = j.state();
        StringBuilder b = new StringBuilder("<div class=\"upd-job-acts\">");
        if (write) {
            if (st == State.TRIAL_PASSED) {
                b.append(applyForm(j, true, "Install and restart now", "restart_alt", card && count(State.TRIAL_PASSED) == 1 ? "filled" : "tonal", "1"))
                        .append(applyForm(j, false, "Install at next restart", "schedule", "outline", ""));
            }
            if (card && st == State.TRIAL_FAILED) {
                b.append(againForm(j, "tonal"));
            }
            if (card && !trial && st == State.TRIAL_FAILED && offered(j)) {
                b.append("<form action=\"" + PAGE + "/install\" method=\"post\" class=\"ops-inline\">").append(M3.hidden("pick." + j.plugin(), "1"))
                        .append(M3.button("tonal", "download", "Try again", M3.confirm("download", "Install without a test?", PluginUpdatesModule.NO_TRIAL_CONFIRM, "Install", false))).append("</form>");
            }
            if (st == State.APPLY_ARMED && !j.swapDone()) {
                b.append("<form action=\"" + PAGE + "/cancel\" method=\"post\" class=\"ops-inline\">").append(M3.hidden("id", j.id())).append(M3.button("outline", "undo", "Withdraw", null)).append("</form>");
            }
            if (s.rollbackAvailable(j)) {
                b.append(rollbackForm(j, false)).append(rollbackForm(j, true));
            }
        }
        b.append(M3.linkButton("text", "article", "Details", PAGE + "/job?id=" + j.id(), null)).append("</div>");
        return b.toString();
    }

    /** One more test of the version the last check offers; empty when there is none. */
    private String againForm(UpdateJob j, String kind) {
        return !write || !trial || !offered(j) ? "" : "<form action=\"" + PAGE + "/trial\" method=\"post\" class=\"ops-inline\">" + M3.hidden("pick." + j.plugin(), "1")
                + M3.button(kind, "science", "Test again", null) + "</form>";
    }

    /** The typed way past a failed test. */
    private String override(UpdateJob j) {
        if (!write || !trial || j.state() != State.TRIAL_FAILED || j.createdAt() <= 0) {
            return "";
        }
        return "<details class=\"upd-more risky\"><summary><span class=\"material-symbols-rounded chev\" aria-hidden=\"true\">expand_more</span><span>Install it anyway</span></summary><form action=\"" + PAGE + "/apply\" method=\"post\" class=\"upd-more-b\">"
                + M3.hidden("id", j.id()) + M3.hidden("override", "1")
                + "<p>Only do this if you know why the test failed. The old version is saved first, and Dash still watches the first minutes.</p><div class=\"upd-line\">"
                + OpsUi.field("Roll out anyway: type " + UpdateService.OVERRIDE_WORD, "<input name=\"typed\" autocomplete=\"off\" spellcheck=\"false\">")
                + M3.button("danger", "warning", "Override and install at next restart", null) + "</div></form></details>";
    }

    /** Whether the last check still offers an update for the plugin of this job. */
    private boolean offered(UpdateJob j) {
        return d != null && d.rows().stream().anyMatch(r -> r.status() == Status.UPDATE && r.compatible() && r.plugin().name().equalsIgnoreCase(j.plugin()));
    }

    private static String applyForm(UpdateJob j, boolean restart, String label, String icon, String kind, String restartValue) {
        return "<form action=\"" + PAGE + "/apply\" method=\"post\" class=\"ops-inline\">" + M3.hidden("id", j.id()) + M3.hidden("restart", restartValue)
                + M3.button(kind, icon, label, (restart ? "" : "data-upd-arm=\"" + M3.esc(j.id()) + "\" ") + M3.confirm(icon, restart ? "Install and restart now?" : "Install at the next restart?",
                restart ? "A backup point of the old jar and config is saved, the server restarts and loads the new version, and the first minutes are watched."
                        : "A backup point of the old jar and config is saved. The new jar is put in place when the server stops next time, then the first minutes are watched.",
                restart ? "Restart now" : "Install", restart)) + "</form>";
    }

    private static String rollbackForm(UpdateJob j, boolean restart) {
        return "<form action=\"" + PAGE + "/rollback\" method=\"post\" class=\"ops-inline\">" + M3.hidden("id", j.id()) + M3.hidden("restart", restart ? "1" : "")
                + M3.button(restart ? "text" : "outline", restart ? "history" : "undo", restart ? "Roll back and restart now" : "Roll back at next restart",
                M3.confirm("undo", "Roll back " + j.plugin() + "?", "The old jar " + j.oldVersion() + " and the saved config are put back while the server is stopped.",
                        "Roll back", restart)) + "</form>";
    }

    // ------------------------------------------------------------------ the updates

    private String lanes() {
        StringBuilder b = new StringBuilder();
        if (d == null) {
            return b.toString();
        }
        if (!d.error().isEmpty()) {
            b.append(OpsUi.callout("warn", "cloud_off", "<b>The last check was not complete.</b> <span>" + M3.esc(d.error()) + "</span>"));
        }
        if (!write) {
            b.append(OpsUi.callout("plain", "visibility", "You can look at the updates, but your account may not install them. Ask an administrator for the permission to manage updates."));
        }
        if (!safe.isEmpty() || !look.isEmpty()) {
            boolean pick = write;
            if (pick) {
                b.append("<form action=\"" + PAGE + (trial ? "/trial" : "/install") + "\" method=\"post\" class=\"upd-pick\" data-ops-checks>");
            }
            if (!safe.isEmpty()) {
                b.append(lane(null, "ready", "verified", "Look safe", "Normal releases with small steps, made for this server.", rows(safe, "ready")));
            }
            if (!look.isEmpty()) {
                b.append(lane(null, "look", "manage_search", "Need a closer look", "Read what is new first, then decide one by one.", rows(look, "look")));
            }
            if (pick) {
                b.append(pickBar()).append("</form>");
            }
        }
        if (!unfit.isEmpty()) {
            b.append(lane(null, "none", "block", "Not for this server yet", "Newer versions exist, but none that you can use here.", rows(unfit, "none")));
        }
        if (!failed.isEmpty()) {
            b.append(lane(null, "bad", "cloud_off", "Could not be checked", "The place where Dash looks did not answer. Check again in a few minutes.", tiles(failed, false)));
        }
        if (d.rows().isEmpty()) {
            b.append(OpsUi.empty("extension_off", dash.web.Words.pick("No plugins found", "No mods found"), null, null));
        }
        if (!unknown.isEmpty()) {
            String how = "<div class=\"upd-help\"><p>" + dash.web.Words.pick("Dash finds new versions on Modrinth. These plugins are not listed there, so you have to look after them yourself.",
                    "Dash finds new versions on Modrinth. These mods are not listed there, so you have to look after them yourself.") + "</p>"
                    + (write ? "<p>Is it on GitHub? Tell Dash the project once, and it is checked like the others.</p><button type=\"button\" class=\"upd-second\" data-upd-tab=\"settings\" data-focus=\"github\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">add_link</span>Add a GitHub project</button>" : "") + "</div>";
            b.append(lane(null, "none", "help", "Not tracked", "Dash does not know where these come from.",
                    fold(unknown.size() + dash.web.Words.pick(unknown.size() == 1 ? " plugin" : " plugins", unknown.size() == 1 ? " mod" : " mods"), how + tiles(unknown, true), current.isEmpty())));
        }
        if (!current.isEmpty()) {
            b.append(lane(null, "ok", "task_alt", "Up to date", "Nothing to do here.",
                    fold(current.size() + dash.web.Words.pick(current.size() == 1 ? " plugin" : " plugins", current.size() == 1 ? " mod" : " mods"), tiles(current, false), safe.isEmpty() && look.isEmpty() && open.isEmpty() && failed.isEmpty())));
        }
        return b.toString();
    }

    private String fold(String title, String body, boolean openIt) {
        return "<details class=\"upd-fold\"" + (openIt ? " open" : "") + "><summary><span>" + title + "</span><span class=\"material-symbols-rounded chev\" aria-hidden=\"true\">expand_more</span></summary><div>" + body + "</div></details>";
    }

    private String tiles(List<Row> rows, boolean notes) {
        StringBuilder b = new StringBuilder("<ul class=\"upd-tiles\">");
        for (Row r : rows) {
            String kind = r.status() == Status.UP_TO_DATE || r.status() == Status.SELF ? "ok" : "none";
            String note = r.status() == Status.SELF ? "Updates itself" : r.status() == Status.UP_TO_DATE ? ("Up to date.".equals(r.note()) ? "" : r.note()) : notes ? shortNote(r) : "";
            b.append("<li>").append(face(r.plugin().name(), kind)).append("<div><b data-i18n-skip translate=\"no\">").append(M3.esc(r.plugin().name())).append("</b><span>")
                    .append(r.currentVersion().isEmpty() ? "unknown version" : "<span data-i18n-skip translate=\"no\">" + M3.esc(r.currentVersion()) + "</span>").append("</span>")
                    .append(note.isEmpty() ? "" : "<small>" + M3.esc(note) + "</small>").append("</div></li>");
        }
        return b.append("</ul>").toString();
    }

    /** The long "not found" note stands above the list once; other reasons are said on the tile. */
    private static String shortNote(Row r) {
        return r.note().startsWith("Not found on Modrinth") ? "" : r.note();
    }

    private String rows(List<Row> rows, String kind) {
        StringBuilder b = new StringBuilder();
        for (Row r : rows) {
            b.append(row(r, kind));
        }
        return b.toString();
    }

    private String row(Row r, String kind) {
        String name = M3.esc(r.plugin().name());
        RemoteVersion v = r.latest();
        Jump jump = jump(r);
        boolean pick = write && r.compatible() && !blocked(r);
        boolean trusted = trial && UpdateSettings.isTrusted(host, r.plugin().name());
        String why = !r.compatible() ? M3.esc(r.note().isBlank() ? "Not marked compatible with this server." : r.note()) + madeFor(v)
                : blocked(r) ? "Another version of it is still on the way. Finish that one first."
                : jump == Jump.MAJOR ? "Big step. Settings or commands may have changed."
                : jump == Jump.TEST ? "A test version, not a finished release."
                : r.denied() ? "You said: never update this one automatically." : "";
        StringBuilder b = new StringBuilder("<article class=\"upd-card\" data-k=\"").append(kind).append("\" id=\"").append(anchor(r)).append("\"><div class=\"upd-card-top\">");
        b.append("<label class=\"upd-tick\">").append(pick ? "<input type=\"checkbox\" name=\"pick." + name + "\" value=\"1\"" + (trusted ? " data-trusted" : "") + " aria-label=\"" + (trial ? "Test " : "Install ") + name + "\">" : "")
                .append(face(r.plugin().name(), kind)).append("</label>");
        b.append("<div class=\"upd-name\"><h3 data-i18n-skip translate=\"no\">").append(name).append("</h3>");
        if (!why.isEmpty()) {
            b.append("<p class=\"why\">").append(why).append("</p>");
        }
        b.append("</div><div class=\"upd-ver\">").append(versions(r.currentVersion(), v.versionNumber())).append("<p>")
                .append("<span class=\"upd-jump\" data-j=\"").append(jump.name().toLowerCase(Locale.ROOT)).append("\">").append(jumpText(jump)).append("</span>");
        String age = age(v.published());
        if (!age.isEmpty()) {
            b.append("<span>").append(age).append("</span>");
        }
        b.append("<span>").append(v.source() == Source.GITHUB ? "GitHub" : "Modrinth").append("</span></p></div>");
        b.append("<div class=\"upd-fit\">");
        if (r.compatible()) {
            b.append(tag("check", minecraft.isEmpty() ? "Fits this server" : "Fits Minecraft " + minecraft, "ok"));
        } else {
            b.append(tag("block", "Incompatible", "err"));
        }
        if (trusted) {
            b.append(tag("bolt", "Trusted", "info"));
        }
        if (r.denied()) {
            b.append(tag("pan_tool", "No auto-update", "neutral"));
        }
        b.append("</div>");
        if (pick) {
            String field = "name=\"pick." + name + "\" value=\"1\" data-only ";
            b.append("<div class=\"upd-do\">").append(trusted ? M3.button("tonal", "bolt", "Install", field + "formaction=\"" + PAGE + "/install\" " + M3.confirm("bolt", "Install without a test?",
                            "You marked it as trusted. The download is checked, the old version is saved and the first minutes are watched.", "Install", false))
                    : trial ? M3.button("tonal", "science", "Test", field)
                    : M3.button("tonal", "download", "Install", field + M3.confirm("download", "Install without a test?", PluginUpdatesModule.NO_TRIAL_CONFIRM, "Install", false))).append("</div>");
        }
        b.append("</div>");
        String preview = ChangelogHtml.preview(v.changelog(), 220);
        if (!v.changelog().isBlank()) {
            b.append("<details class=\"upd-log\"><summary><span class=\"material-symbols-rounded chev\" aria-hidden=\"true\">expand_more</span><b>What is new</b><span class=\"peek\" data-i18n-skip translate=\"no\">")
                    .append(M3.esc(preview)).append("</span></summary><div class=\"upd-notes\" data-i18n-skip translate=\"no\">").append(ChangelogHtml.render(v.changelog())).append("</div></details>");
        } else if (r.compatible()) {
            b.append("<p class=\"upd-nolog\">The author did not write down what is new.</p>");
        }
        return b.append("</article>").toString();
    }

    private static String madeFor(RemoteVersion v) {
        List<String> g = v.gameVersions();
        return g.isEmpty() ? "" : " <span>Made for Minecraft " + M3.esc(g.size() == 1 ? g.get(0) : g.get(0) + " - " + g.get(g.size() - 1)) + ".</span>";
    }

    private static String tag(String icon, String text, String tone) {
        return "<span class=\"upd-tag\" data-tone=\"" + tone + "\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">" + icon + "</span><span>" + M3.esc(text) + "</span></span>";
    }

    private static String jumpText(Jump j) {
        return switch (j) {
            case FIX -> "Small fix";
            case FEATURE -> "New features";
            case MAJOR -> "Major version";
            case TEST -> "Test version";
        };
    }

    private String age(String published) {
        try {
            return AdpUi.ago(Instant.parse(published).toEpochMilli(), now);
        } catch (RuntimeException ex) {
            return published.length() >= 10 ? M3.esc(published.substring(0, 10)) : "";
        }
    }

    /** "4.2.1 to 4.2.3" with the part that changed set apart. */
    static String versions(String from, String to) {
        String a = from == null || from.isEmpty() ? "?" : from;
        String b = to == null || to.isEmpty() ? "?" : to;
        int same = 0;
        for (int i = 0; i < Math.min(a.length(), b.length()) && a.charAt(i) == b.charAt(i); i++) {
            if (!Character.isLetterOrDigit(a.charAt(i))) {
                same = i + 1;
            }
        }
        return "<div class=\"upd-v\" data-i18n-skip translate=\"no\"><span>" + M3.esc(a) + "</span><span class=\"material-symbols-rounded\" aria-hidden=\"true\">arrow_forward</span><strong title=\"" + M3.esc(b) + "\">"
                + M3.esc(b.substring(0, same)) + "<em>" + M3.esc(b.substring(same)) + "</em></strong></div>";
    }

    /** Appears as soon as something is ticked. */
    private String pickBar() {
        StringBuilder b = new StringBuilder("<div class=\"ops-sticky upd-bar\" data-ops-bar><span class=\"n\"><b data-ops-selected>0</b> <span>selected</span></span><button type=\"button\" class=\"upd-all\" data-ops-pick-all>Select all or none</button><span class=\"ops-spacer\"></span>");
        boolean anyTrusted = trial && java.util.stream.Stream.concat(safe.stream(), look.stream()).anyMatch(r -> UpdateSettings.isTrusted(host, r.plugin().name()));
        if (!trial || anyTrusted) {
            b.append("<label class=\"upd-now\"").append(anyTrusted ? " data-needs-trust" : "").append("><input type=\"checkbox\" name=\"restart_direct\" value=\"1\"><span>Restart the server right after</span></label>");
        }
        if (anyTrusted) {
            b.append("<button type=\"submit\" class=\"upd-second\" data-needs-trust formaction=\"" + PAGE + "/install\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">bolt</span>Install selected without test</button>");
        }
        b.append(trial ? "<button type=\"submit\" class=\"upd-main\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">science</span>Test selected updates</button>"
                : "<button type=\"submit\" class=\"upd-main\" " + M3.confirm("download", "Install without a test?", PluginUpdatesModule.NO_TRIAL_CONFIRM, "Install", false)
                + "><span class=\"material-symbols-rounded\" aria-hidden=\"true\">download</span>Install selected updates</button>");
        return b.append("</div>").toString();
    }

    // ------------------------------------------------------------------ history and old versions

    private String history() {
        StringBuilder b = new StringBuilder("<section class=\"upd-box\"><header><h2>").append(trial ? "Tests, rollouts and rollbacks" : "Installations and rollbacks").append("</h2></header>");
        if (past.isEmpty()) {
            return b.append(open.isEmpty() ? OpsUi.empty("history", trial ? "No update tests yet" : "Nothing installed yet", "Finished updates are listed here, with a way back to the old version.", null)
                    : OpsUi.empty("history", "Nothing finished yet", "Finished updates are listed here, with a way back to the old version.", null)).append("</section>").toString();
        }
        b.append("<ol class=\"upd-line-list\">");
        int shown = 0;
        for (UpdateJob j : past) {
            if (shown++ >= 25) {
                break;
            }
            b.append(pastJob(j));
        }
        return b.append("</ol></section>").toString();
    }

    private String pastJob(UpdateJob j) {
        State st = j.state();
        String icon = switch (st) {
            case CONFIRMED -> "check";
            case ROLLED_BACK, ROLLBACK_ARMED -> "undo";
            case TRIAL_FAILED -> "close";
            case CANCELLED -> "remove";
            default -> "schedule";
        };
        String kind = st == State.CONFIRMED ? "ok" : st == State.TRIAL_FAILED ? "bad" : st == State.ROLLED_BACK || st == State.ROLLBACK_ARMED ? "look" : "none";
        return "<li data-k=\"" + kind + "\"><span class=\"dot material-symbols-rounded\" aria-hidden=\"true\">" + icon + "</span><details class=\"upd-past-job\"><summary><div class=\"upd-name\"><h3 data-i18n-skip translate=\"no\">"
                + M3.esc(j.plugin()) + "</h3>" + versions(j.oldVersion(), j.newVersion()) + "</div><span class=\"upd-end\"><b>" + label(st) + "</b><time datetime=\"" + Instant.ofEpochMilli(j.updatedAt()) + "\" title=\""
                + M3.esc(STAMP.format(Instant.ofEpochMilli(j.updatedAt()))) + "\">" + AdpUi.ago(j.updatedAt(), now) + "</time></span><span class=\"material-symbols-rounded chev\" aria-hidden=\"true\">expand_more</span></summary><div class=\"upd-past-b\">"
                + say(j) + result(j, false) + jobActions(j, false) + override(j) + "</div></details></li>";
    }

    /** The state of a job in one or two words; without a trial the two trial states are the download. */
    private String label(State st) {
        return switch (st) {
            case TRIAL_RUNNING -> trial ? "Testing" : "Downloading";
            case TRIAL_PASSED -> trial ? "Test passed" : "Downloaded";
            case TRIAL_FAILED -> trial ? "Test failed" : "Download failed";
            case APPLY_ARMED -> "Waiting for a restart";
            case WATCHING -> "Being watched";
            case CONFIRMED -> "Installed";
            case ROLLBACK_ARMED -> "Going back";
            case ROLLED_BACK -> "Rolled back";
            case CANCELLED -> "Withdrawn";
        };
    }

    private String archive() {
        List<UpdateArchive.Entry> entries = s.archive().entries();
        int days = settings.retentionDays();
        StringBuilder b = new StringBuilder("<section class=\"upd-box\"><header><h2>Update archive</h2><p>")
                .append(dash.web.Words.pick("Every rollout keeps the old jar and the plugin's config folder for ", "Every rollout keeps the old jar and the mod's config folder for "))
                .append(days).append(" days, so any update can be rolled back.</p></header>");
        if (entries.isEmpty()) {
            b.append(OpsUi.empty("inventory_2", "Nothing archived", null, null));
        } else {
            b.append("<ul class=\"upd-arch\">");
            for (UpdateArchive.Entry e : entries) {
                long left = Math.max(0, (e.createdAt() + days * UpdateArchive.DAY - now) / UpdateArchive.DAY);
                b.append("<li style=\"--w:").append(Math.max(2, Math.min(100, Math.round(100.0 * left / Math.max(1, days))))).append("%\"><div><b data-i18n-skip translate=\"no\">").append(M3.esc(e.plugin())).append(' ').append(M3.esc(e.oldVersion()))
                        .append("</b><small>").append(OpsUi.bytes(e.bytes())).append(e.hasConfig() ? e.configComplete() ? " with settings" : ", settings too large, partly saved" : ", no settings folder").append("</small></div><span>")
                        .append(left == 1 ? "1 day left" : left + " days left").append("</span><i aria-hidden=\"true\"></i></li>");
            }
            b.append("</ul>");
        }
        if (write) {
            long[] logs = s.usage("trials");
            long[] dl = s.usage("staging");
            b.append("<div class=\"upd-clean\"><h3>Free up space</h3>");
            if (trial) {
                b.append(clearForm("logs", "Delete test boot logs", logs, "The saved consoles of past test boots are deleted. The update history stays."));
            }
            b.append(clearForm("downloads", "Delete leftover downloads", dl, trial ? "Downloaded jars that no update needs any more are deleted. Downloads of passed tests and armed rollouts are kept."
                    : PluginUpdatesModule.NO_TRIAL_DOWNLOADS));
            b.append("<p>Old versions stay until their time is up. The security audit log can never be cleared.</p></div>");
        }
        return b.append("</section>").toString();
    }

    private static String clearForm(String what, String label, long[] usage, String text) {
        return "<form action=\"" + PAGE + "/clear\" method=\"post\">" + M3.hidden("what", what)
                + M3.button("outline", "delete_sweep", label, (usage[0] == 0 ? "disabled " : "") + M3.confirm("delete_sweep", "Delete?", text, "Delete", true))
                + "<small>" + (usage[0] == 0 ? "Nothing to delete" : usage[0] + (usage[0] == 1 ? " file, " : " files, ") + OpsUi.bytes(usage[1])) + "</small></form>";
    }

    // ------------------------------------------------------------------ settings

    private static String box(String icon, String title, String text, String body) {
        return "<fieldset class=\"upd-set\"><legend><span class=\"material-symbols-rounded\" aria-hidden=\"true\">" + icon + "</span><span><b>" + title + "</b><small>" + text + "</small></span></legend>" + body + "</fieldset>";
    }

    /** A labelled M3 switch: a real check box (keyboard, no script needed) that posts {@code name=1}. */
    private static String toggle(String name, boolean on, String label, String help) {
        return "<label class=\"upd-sw\"><span><b>" + label + "</b><small>" + help + "</small></span><input type=\"checkbox\" role=\"switch\" name=\"" + name + "\" value=\"1\"" + (on ? " checked" : "") + "><i aria-hidden=\"true\"></i></label>";
    }

    private static String picks(String field, String value, String[][] options) {
        StringBuilder b = new StringBuilder("<div class=\"ops-chips\">");
        for (String[] o : options) {
            b.append("<button type=\"button\" class=\"ops-pick\" data-ops-fill=\"").append(field).append("\" data-v=\"").append(o[0]).append("\" aria-pressed=\"").append(o[0].equals(value)).append("\">").append(o[1]).append("</button>");
        }
        return b.append("</div>").toString();
    }

    private static String help(String text) {
        return "<p class=\"help\">" + text + "</p>";
    }

    private String settings() {
        UpdateSettings st = settings;
        String every = String.valueOf(st.checkIntervalHours());
        StringBuilder b = new StringBuilder("<form action=\"" + PAGE + "/settings\" method=\"post\" class=\"upd-form\" data-upd-settings><div class=\"upd-sets\">");
        b.append(box("search", "Looking for updates", "How often Dash looks, and who hears about it. Looking never changes anything.",
                picks("interval", every, new String[][]{{"0", "Never"}, {"6", "Every 6 hours"}, {"24", "Every day"}, {"168", "Every week"}})
                        + OpsUi.field("Check every (hours, 0 = never)", "<input name=\"interval\" type=\"number\" min=\"0\" max=\"720\" value=\"" + every + "\">")
                        + toggle("notify", st.notifyNew(), "Tell the staff about new updates", "Everyone in the team who gets panel messages. Nothing is installed.")));
        String deny = OpsUi.field(dash.web.Words.pick("Never update automatically (plugin names, one per line)", "Never update automatically (mod names, one per line)"),
                "<textarea name=\"deny\" rows=\"3\" spellcheck=\"false\">" + M3.esc(String.join("\n", st.deny())) + "</textarea>");
        if (trial) {
            b.append(box("auto_mode", "Installing by itself", "Off by default. Only small fixes that passed their test are ever installed this way.",
                    toggle("auto_patch", st.autoApplyPatch(), "Install small fixes automatically", "For example 4.2.1 to 4.2.3, and only during the hours below.")
                            + OpsUi.field("Maintenance window (for example 2-5 or 23:00-06:00)", "<input name=\"window\" value=\"" + M3.esc(st.window()) + "\" maxlength=\"24\">")
                            + help("Leave this empty and nothing is ever installed by itself. The server only restarts when nobody is online.") + deny));
        } else {
            b.append(box("pan_tool", "Leave these alone", "Dash still shows their updates, but does not send a message about them.", deny));
        }
        b.append(box("verified_user", "After an update", "How long Dash keeps an eye on it, and how long you can go back.",
                "<div class=\"ops-fields\">" + OpsUi.field("Watch the first minutes after a rollout", "<input name=\"watch\" type=\"number\" min=\"1\" max=\"120\" value=\"" + st.watchMinutes() + "\">")
                        + OpsUi.field("Keep old versions for (days)", "<input name=\"retention\" type=\"number\" min=\"1\" max=\"365\" value=\"" + st.retentionDays() + "\">") + "</div>"
                        + OpsUi.field("When the server must restart", "<select name=\"restart_mode\"><option value=\"restart\"" + ("restart".equals(st.restartMode()) ? " selected" : "")
                        + ">Restart it (needs a restart script or host)</option><option value=\"stop\"" + ("stop".equals(st.restartMode()) ? " selected" : "") + ">Stop it (my host starts it again)</option></select>")
                        + help("Not sure? If your server comes back by itself after a stop, choose the second one.")));
        StringBuilder gh = new StringBuilder();
        for (Map.Entry<String, String> e : st.githubSources().entrySet()) {
            gh.append(e.getKey()).append('=').append(e.getValue()).append('\n');
        }
        b.append(box("add_link", "Projects on GitHub", dash.web.Words.pick("Plugins on Modrinth are found by themselves. Add the others here.", "Mods on Modrinth are found by themselves. Add the others here."),
                OpsUi.field(dash.web.Words.pick("One per line: PluginName=owner/repo", "One per line: ModName=owner/repo"), "<textarea name=\"github\" rows=\"3\" spellcheck=\"false\">" + M3.esc(gh.toString()) + "</textarea>")
                        + help("Open the project on GitHub. The part of the address after github.com/ is the owner and the repo.")));
        if (trial) {
            b.append(box("bolt", "Skip the test", "Without the test boot a broken update is only noticed on the live server. The watch after the rollout and the rollback still work.",
                    OpsUi.field(dash.web.Words.pick("Trusted plugins (names, one per line)", "Trusted mods (names, one per line)"), "<textarea name=\"trusted\" rows=\"3\" spellcheck=\"false\">" + M3.esc(String.join("\n", UpdateSettings.trusted(host))) + "</textarea>")
                            + toggle("trust_all", UpdateSettings.trustAll(host), dash.web.Words.pick("Trust every plugin", "Trust every mod"), "Skips the test for all updates. Not recommended.")));
        }
        return b.append("</div><div class=\"upd-save\"><span data-upd-dirty hidden>You have changes that are not saved.</span><button type=\"submit\" class=\"upd-main\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">save</span>Save settings</button></div></form>").toString();
    }

    // ------------------------------------------------------------------ the page of one update

    String job(UpdateJob j) {
        StringBuilder b = new StringBuilder("<div class=\"upd\"><div class=\"upd-back\">")
                .append(M3.linkButton("text", "arrow_back", dash.web.Words.pick("Back to plugin updates", "Back to mod updates"), PAGE, null)).append("</div>");
        String kind = switch (j.state()) {
            case TRIAL_FAILED, ROLLBACK_ARMED -> "bad";
            case TRIAL_PASSED, CONFIRMED -> "ok";
            case ROLLED_BACK, CANCELLED -> "none";
            default -> "busy";
        };
        b.append("<section class=\"upd-job one\" data-k=\"").append(kind).append("\"><div class=\"upd-job-top\">").append(face(j.plugin(), kind)).append("<div class=\"upd-name\"><h1 data-i18n-skip translate=\"no\">").append(M3.esc(j.plugin()))
                .append("</h1>").append(versions(j.oldVersion(), j.newVersion())).append("</div><span class=\"upd-end\"><b>").append(label(j.state())).append("</b><time>").append(AdpUi.ago(j.updatedAt(), now)).append("</time></span></div>")
                .append("<div class=\"upd-job-say\">").append(say(j)).append("</div>").append(result(j, true).replace("What went wrong", "Result and changes")).append("<div class=\"upd-meta plain\">")
                .append(fact("public", "github".equalsIgnoreCase(j.source()) ? "GitHub" : "Modrinth")).append(j.createdBy().isBlank() ? "" : fact("person", "Started by " + j.createdBy()))
                .append(j.baselineTps() > 0 ? fact("speed", "TPS before: " + Math.round(j.baselineTps() * 10) / 10.0) : "").append("</div></section>");
        b.append("<section class=\"upd-box\"><header><h2>History</h2></header><ol class=\"upd-line-list slim\">");
        for (String line : j.history()) {
            int bar = line.indexOf('|');
            long t = 0;
            try {
                t = Long.parseLong(line.substring(0, Math.max(0, bar)));
            } catch (NumberFormatException ignored) {
                // keep zero
            }
            b.append("<li data-k=\"none\"><span class=\"dot\" aria-hidden=\"true\"></span><div><b>").append(M3.esc(bar < 0 ? line : line.substring(bar + 1))).append("</b><time>").append(M3.esc(STAMP.format(Instant.ofEpochMilli(t)))).append("</time></div></li>");
        }
        b.append("</ol></section>");
        String log = trial ? s.trialLog(j.batchId(), 60_000) : "";
        if (!log.isEmpty()) {
            b.append("<section class=\"upd-box\"><header><h2>Console of the isolated boot</h2></header><pre class=\"upd-console\" tabindex=\"0\">").append(M3.esc(log)).append("</pre></section>");
        }
        return b.append("</div>").toString();
    }

    /** Every English text of this page (and of its script) for the translation list; {0} {1} mark dynamic parts. */
    static final List<String> TEXTS = List.of(
            "Updates",
            "History",
            "Settings",
            "Test",
            "Install",
            "Restart",
            "Watch",
            "Download",
            "Save",
            "Stop",
            "Start",
            "Details",
            "Latest",
            "Installed",
            "1 change is prepared and takes effect when the server restarts.",
            "{0} changes are prepared and take effect when the server restarts.",
            "1 day left",
            "{0} days left",
            "1 file, {0}",
            "{0} files, {1}",
            "{0} with settings",
            "{0}, no settings folder",
            "{0}, settings too large, partly saved",
            "1 newer version exists, but it is not made for this server.",
            "{0} newer versions exist, but they are not made for this server.",
            "1 update is downloaded",
            "{0} updates are downloaded",
            "1 update is ready",
            "{0} updates are ready",
            "1 update passed its test",
            "{0} updates passed their test",
            "Testing 1 update",
            "Testing {0} updates",
            "Preparing 1 update",
            "Preparing {0} updates",
            "A copy of your server is starting with this version.",
            "A copy of your server starts with the new versions. That takes a minute or two, and your players notice nothing.",
            "A copy of your server starts with the new versions. Your players notice nothing.",
            "A newer version of this panel is out. Download it now; your server keeps running.",
            "A test version, not a finished release.",
            "Add a GitHub project",
            "After an update",
            "All of them are normal releases and fit this server.",
            "Almost done",
            "Another version of it is still on the way. Finish that one first.",
            "Automatic checks are off",
            "Being watched",
            "Big step. Settings or commands may have changed.",
            "Checked {0}",
            "Check again",
            "Check for updates",
            "Not checked yet",
            "Everything is up to date",
            "Tested before installed",
            "Verified download",
            "Choose when to install",
            "Could not be checked",
            "Dash decided this:",
            "Dash does not know where these come from.",
            "Dash still shows their updates, but does not send a message about them.",
            "Dash watches for {0} min and brings the old version back if something breaks.",
            "Delete leftover downloads",
            "Delete test boot logs",
            "Did not work",
            "Download failed",
            "Downloaded",
            "Downloading",
            "Testing",
            "Test passed",
            "Test failed",
            "Rolled back",
            "Withdrawn",
            "Going back",
            "Waiting for a restart",
            "Every file is compared with the checksum its publisher gave.",
            "Everyone in the team who gets panel messages. Nothing is installed.",
            "Finished updates are listed here, with a way back to the old version.",
            "Never",
            "Every 6 hours",
            "Every day",
            "Every week",
            "Fits Minecraft {0}",
            "Fits this server",
            "For example 4.2.1 to 4.2.3, and only during the hours below.",
            "Free up space",
            "How long Dash keeps an eye on it, and how long you can go back.",
            "How often Dash looks, and who hears about it. Looking never changes anything.",
            "If something goes wrong in the first minutes, the old version comes back by itself.",
            "If the test goes well, you choose when to install.",
            "Install all at the next restart",
            "Install all at the next restart?",
            "Install it anyway",
            "Install small fixes automatically",
            "Install the safe update",
            "Install the {0} safe updates",
            "Test the safe update",
            "Test the {0} safe updates",
            "Install selected updates",
            "Test selected updates",
            "Install selected without test",
            "Install without a test?",
            "Installations and rollbacks",
            "Tests, rollouts and rollbacks",
            "Installed although the test failed, by {0}.",
            "Installed and being watched",
            "Installing by itself",
            "Is it on GitHub? Tell Dash the project once, and it is checked like the others.",
            "It is a normal release and fits this server.",
            "It ran without problems for the whole watch.",
            "It runs on your server now. Dash watches the first minutes and goes back by itself if it breaks.",
            "Leave these alone",
            "Leave this empty and nothing is ever installed by itself. The server only restarts when nobody is online.",
            "Look safe",
            "Looking for updates",
            "Made for Minecraft {0}.",
            "Small fix",
            "New features",
            "Major version",
            "Test version",
            "Need a closer look",
            "Newer versions exist, but none that you can use here.",
            "Next check in {0} h",
            "Next check within the hour",
            "Normal releases with small steps, made for this server.",
            "Not for this server yet",
            "Not sure? If your server comes back by itself after a stop, choose the second one.",
            "Not tested before it was installed.",
            "Nothing finished yet",
            "Nothing installed yet",
            "No update tests yet",
            "Nothing of these was installed. Your server is unchanged.",
            "Nothing on your server has changed yet. Install now, or let the next restart do it.",
            "Nothing to delete",
            "Nothing to do here.",
            "Nothing was changed. Your server probably could not reach the internet for a moment. Try again in a few minutes.",
            "Off by default. Only small fixes that passed their test are ever installed this way.",
            "Old versions and settings are saved, then the new files are loaded.",
            "Old versions stay until their time is up. The security audit log can never be cleared.",
            "On the way",
            "Only do this if you know why the test failed. The old version is saved first, and Dash still watches the first minutes.",
            "Open the project on GitHub. The part of the address after github.com/ is the owner and the repo.",
            "Players are disconnected and the worlds are saved.",
            "Projects on GitHub",
            "Read what is new before you install it.",
            "Read what is new before you install them.",
            "Read what is new first, then decide one by one.",
            "Reason:",
            "Result and changes",
            "Restart the server",
            "Select all or none",
            "selected",
            "Skip the test",
            "Skips the test for all updates. Not recommended.",
            "Start the server from your host. The panel comes back with the new version.",
            "Started by {0}",
            "TPS before: {0}",
            "Tell the staff about new updates",
            "Test again",
            "Try again",
            "The author did not write down what is new.",
            "The check did not work",
            "The download did not work. Nothing was installed and your server runs the old version.",
            "The download was checked. It is ready to install.",
            "The file is being downloaded and checked.",
            "The files are downloaded and checked. Your server keeps running as it is.",
            "The last check was not complete.",
            "The latest version shown may be out of date. Try again in a few minutes.",
            "The new file is fetched and checked. Nothing changes yet.",
            "The new files are put in place when the server stops.",
            "The new version is downloaded. It is put in place the next time the server stops.",
            "The old version and its settings are kept, so you can go back.",
            "The old version and its settings were put back.",
            "The old version and the settings of each one are saved first. The new files are put in place when the server stops next time.",
            "The old version comes back when the server stops next time.",
            "The place where Dash looks did not answer. Check again in a few minutes.",
            "The server has started since the last check, so this list is empty. Check again to fill it.",
            "The test found a problem. Nothing was installed and your server runs the old version.",
            "The test went well. Install it when it suits you.",
            "The updater is off",
            "Updates you have started. This page keeps itself up to date.",
            "What is new",
            "What went wrong",
            "You are running the newest version of this panel.",
            "You can look at the updates, but your account may not install them. Ask an administrator for the permission to manage updates.",
            "You decide",
            "You have changes that are not saved.",
            "You marked it as trusted. The download is checked, the old version is saved and the first minutes are watched.",
            "You said: never update this one automatically.",
            "You stopped this update before anything was changed.",
            "{0} looks safe. {1} needs a closer look first.",
            "{0} looks safe. {1} need a closer look first.",
            "{0} look safe. {1} needs a closer look first.",
            "{0} look safe. {1} need a closer look first.",
            "on the way",
            "did not work",
            "look safe",
            "need a look",
            "up to date",
            "cannot be updated here",
            "could not be checked",
            "The test could not run. Nothing was installed and your server runs the old version.",
            "unknown version",
            "This takes a few seconds. Nothing is changed.",
            "Not every update could be prepared. Look at the ones that are left.",
            "Prepared. The next restart installs them.",
            "Up to date",
            "Ready to apply",
            "Update available",
            "Not tracked",
            "Incompatible",
            "Updates itself",
            "Trusted",
            "No auto-update",
            "Nothing archived",
            "Update archive",
            "Roll back {0}?",
            "The old jar {0} and the saved config are put back while the server is stopped.",
            dash.web.Words.pick("Dash can look up every installed plugin and tell you what is new. Nothing is changed.", "Dash can look up every installed mod and tell you what is new. Nothing is changed."),
            dash.web.Words.pick("Dash finds new versions on Modrinth. These plugins are not listed there, so you have to look after them yourself.", "Dash finds new versions on Modrinth. These mods are not listed there, so you have to look after them yourself."),
            dash.web.Words.pick("Plugins on Modrinth are found by themselves. Add the others here.", "Mods on Modrinth are found by themselves. Add the others here."),
            dash.web.Words.pick("One per line: PluginName=owner/repo", "One per line: ModName=owner/repo"),
            dash.web.Words.pick("There is no newer version for any plugin that Dash can look up.", "There is no newer version for any mod that Dash can look up."),
            dash.web.Words.pick("Trust every plugin", "Trust every mod"),
            dash.web.Words.pick("Trusted plugins (names, one per line)", "Trusted mods (names, one per line)"),
            dash.web.Words.pick("No plugins found", "No mods found"),
            dash.web.Words.pick("1 plugin", "1 mod"),
            dash.web.Words.pick("{0} plugins", "{0} mods"),
            dash.web.Words.pick("Every rollout keeps the old jar and the plugin's config folder for {0} days, so any update can be rolled back.", "Every rollout keeps the old jar and the mod's config folder for {0} days, so any update can be rolled back."));
}
