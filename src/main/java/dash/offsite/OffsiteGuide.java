package dash.offsite;

import dash.ops.OpsUi;
import dash.web.M3;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The guided setup of the offsite backups, main admin only: seven steps, one at a time, drawn by the server and addressed with
 * {@code /offsite?step=...}. It leads the page until offsite backups are on for the first time and stays reachable later. The
 * forms post to the normal routes; because "/save" always writes every setting, each form carries the settings it does not
 * show as hidden fields ({@link #carry}). Credentials are never written into the page. Platform free.
 */
final class OffsiteGuide {
    private static final String PAGE = OffsiteModule.PAGE;

    /** key, icon, short name, headline, one sentence. */
    private static final String[][] STEPS = {
            {"why", "shield", "What this is", "Keep your backups somewhere else, too", "A backup on this machine is lost together with the machine. Dash can put an encrypted copy of every backup in a second place."},
            {"where", "cloud", "Choose a place", "Where should the copies go?", "Choose one place. You can change it later."},
            {"details", "link", "Connect it", "Connect the place", "Do these steps from top to bottom."},
            {"passphrase", "key", "Passphrase", "Choose a passphrase", "Dash locks every copy with it before the copy leaves this server."},
            {"plan", "schedule", "How often", "How often, and how many?", "These suggestions suit most servers. Change them only when you know why."},
            {"test", "network_check", "Test it", "Test the connection", "Dash writes a tiny test file to the place, reads it back and deletes it."},
            {"on", "rocket_launch", "Switch on", "Switch it on", "Everything is ready. Check it once more, then start."}};

    private OffsiteGuide() {
    }

    /** What the guide needs to know; {@code target} and {@code provider} are the raw query values. */
    record Model(OffsiteService service, OffsiteSettings settings, String target, String provider, String way, long now) {
        Model(OffsiteService service, String target, String provider, String way, long now) {
            this(service, service.settings(), target, provider, way, now);
        }

        boolean placeReady() {
            return service.targetProblem(settings) == null;
        }

        boolean passphraseReady() {
            return service.store().hasSecret(OffsiteStore.PASSPHRASE) && settings.confirmedStored();
        }

        boolean checked() {
            OffsiteService.Check c = service.lastCheck();
            return c != null && c.ok();
        }
    }

    // ------------------------------------------------------------------ navigation

    private static int index(String step) {
        for (int i = 0; i < STEPS.length; i++) {
            if (STEPS[i][0].equals(step)) {
                return i;
            }
        }
        return -1;
    }

    /** {@code raw} when it is a known step, else null. */
    static String step(String raw) {
        return raw == null || index(raw) < 0 ? null : raw;
    }

    static String next(String step) {
        return STEPS[Math.min(index(step) + 1, STEPS.length - 1)][0];
    }

    static String target(String raw) {
        return OffsiteSettings.TARGET_FOLDER.equals(raw) || OffsiteSettings.TARGET_S3.equals(raw) || OffsiteSettings.TARGET_DRIVE.equals(raw) ? raw : null;
    }

    static String provider(String raw) {
        for (String[] p : OffsiteHowTo.PROVIDERS) {
            if (p[0].equals(raw)) {
                return raw;
            }
        }
        return null;
    }

    static String way(String raw) {
        return OffsiteSettings.WAY_GOOGLE.equals(raw) || OffsiteSettings.WAY_SERVICE.equals(raw) ? raw : null;
    }

    /** The guide leads the page as long as offsite backups never ran. */
    static boolean leads(Model m) {
        return !m.settings().enabled() && m.service().status().get("lastUpload") == null && m.service().status().get("lastTest") == null;
    }

    /** The step to continue with. */
    static String resume(Model m) {
        if (m.settings().target().isEmpty()) {
            return m.passphraseReady() ? "where" : "why";
        }
        return !m.placeReady() ? "details" : !m.passphraseReady() ? "passphrase" : !m.checked() ? "test" : "on";
    }

    private static boolean done(Model m, String step) {
        return switch (step) {
            case "why", "where" -> !m.settings().target().isEmpty();
            case "details" -> m.placeReady();
            case "passphrase" -> m.passphraseReady();
            case "plan" -> m.placeReady() && m.passphraseReady() && (m.checked() || m.settings().enabled());
            case "test" -> m.checked() || m.settings().enabled() && m.service().status().get("lastUpload") instanceof Map<?, ?> up && Boolean.TRUE.equals(up.get("ok"));
            default -> m.settings().enabled();
        };
    }

    private static String href(String step) {
        return PAGE + "?step=" + step;
    }

    // ------------------------------------------------------------------ page

    static String body(Model m, String step) {
        int at = index(step);
        StringBuilder rail = new StringBuilder("<nav class=\"og-rail\" aria-label=\"Setup steps\"><ol>");
        for (int i = 0; i < STEPS.length; i++) {
            boolean here = i == at;
            boolean done = done(m, STEPS[i][0]);
            rail.append("<li><a href=\"").append(href(STEPS[i][0])).append("\" data-m3-soft class=\"").append(here ? "here" : done ? "done" : "").append("\"").append(here ? " aria-current=\"step\"" : "")
                    .append("><span class=\"og-dot\">").append(done && !here ? M3.icon("check", 18) : String.valueOf(i + 1)).append("</span><span class=\"og-rt\">").append(M3.esc(STEPS[i][2])).append("</span></a></li>");
        }
        rail.append("</ol></nav>");
        String[] s = STEPS[at];
        boolean started = m.settings().enabled() || m.service().status().get("lastUpload") != null;
        String head = "<header class=\"og-head\"><div class=\"og-badge\" aria-hidden=\"true\">" + M3.shapeSvg(at * 4 + 1, 72, "var(--pc)", "") + M3.icon(s[1], 32) + "</div><div><div class=\"og-kick\">Step " + (at + 1) + " of " + STEPS.length
                + "</div><h1>" + M3.esc("details".equals(step) ? detailsTitle(m) : s[3]) + "</h1><p>" + M3.esc("details".equals(step) ? detailsSub(m) : s[4]) + "</p></div>"
                + (started ? M3.linkButton("ghost", "close", "Close the guide", PAGE, "data-m3-soft") : "") + "</header>";
        String content = switch (step) {
            case "why" -> why();
            case "where" -> where(m);
            case "details" -> details(m);
            case "passphrase" -> passphrase(m);
            case "plan" -> plan(m);
            case "test" -> test(m);
            default -> on(m);
        };
        OffsiteStore store = m.service().store();
        String direct = "<div class=\"ops-card of-recover\">" + OpsUi.details("tune", "All settings on one page", "Without the guide, for people who know what to enter.", false,
                OffsiteView.settingsForm(m.settings(), store.hasSecret(OffsiteStore.S3_SECRET), store.hasSecret(OffsiteStore.DRIVE_KEY), m.service().driveAccount().view())) + "</div>"
                + (m.passphraseReady() ? OffsiteView.passphraseCard(m.service().status()) : "");
        return "<section class=\"og\">" + rail + "<div class=\"og-main\">" + head + content + "</div></section>" + (started ? "" : direct + OffsiteView.recoveryCard());
    }

    private static String nav(String back, String primary) {
        return "<div class=\"og-nav\">" + (back == null ? "" : M3.linkButton("ghost", "arrow_back", "Back", href(back), "data-m3-soft")) + "<span class=\"ops-spacer\"></span>" + primary + "</div>";
    }

    private static String forward(String to, String label) {
        return M3.linkButton("filled", "arrow_forward", label, href(to), "data-m3-soft");
    }

    /** The box "what to do now"; empty without advice. */
    static String adviceBox(List<String> advice) {
        if (advice.isEmpty()) {
            return "";
        }
        StringBuilder b = new StringBuilder("<b>What to do now</b><ul class=\"og-adv\">");
        for (String a : advice) {
            b.append("<li>").append(M3.esc(a)).append("</li>");
        }
        return OpsUi.callout("warn", "build", "<div>" + b + "</ul></div>");
    }

    // ------------------------------------------------------------------ hidden settings

    /** Hidden fields for every setting that {@code shown} does not name, so that a guide form changes only what it shows. */
    private static String carry(OffsiteSettings s, String... shown) {
        Map<String, String> f = new LinkedHashMap<>();
        f.put("enabled", s.enabled() ? "1" : "0");
        f.put("target", s.target());
        f.put("folder_path", s.folderPath());
        f.put("s3_endpoint", s.s3Endpoint());
        f.put("s3_region", s.s3Region());
        f.put("s3_bucket", s.s3Bucket());
        f.put("s3_prefix", s.s3Prefix());
        f.put("s3_path_style", s.s3PathStyle() ? "1" : "0");
        f.put("drive_folder_id", s.driveFolderId());
        f.put("drive_way", s.driveWay());
        f.put("mode", s.mode());
        f.put("interval_hours", String.valueOf(s.intervalHours()));
        f.put("keep_last", String.valueOf(s.keepLast()));
        f.put("keep_days", String.valueOf(s.keepDays()));
        f.put("bandwidth_kbps", String.valueOf(s.bandwidthKbps()));
        f.put("notify_on_failure", s.notifyOnFailure() ? "1" : "0");
        f.put("test_enabled", s.testEnabled() ? "1" : "0");
        f.put("test_interval_days", String.valueOf(s.testIntervalDays()));
        f.put("test_disk_limit_mb", String.valueOf(s.testDiskLimitMb()));
        for (String name : shown) {
            f.remove(name);
        }
        StringBuilder b = new StringBuilder();
        f.forEach((k, v) -> b.append(hidden(k, v)));
        return b.toString();
    }

    private static String hidden(String name, String value) {
        return "<input type=\"hidden\" name=\"" + name + "\" value=\"" + M3.esc(value) + "\">";
    }

    private static String form(String route, String step, String inner) {
        return "<form action=\"" + PAGE + route + "\" method=\"post\" autocomplete=\"off\" class=\"ops-form\" data-of-draft=\"" + step + "\">" + hidden("guide", step) + inner + "</form>";
    }

    // ------------------------------------------------------------------ the steps

    private static String point(String icon, String title, String text) {
        return "<li>" + M3.icon(icon, 24) + "<b>" + M3.esc(title) + "</b><span>" + M3.esc(text) + "</span></li>";
    }

    private static String why() {
        return "<ul class=\"og-points\">" + point("inventory_2", "Dash makes a backup", "As before, on this server.")
                + point("lock", "It locks the copy", "With a passphrase only you know. The storage provider cannot read it.")
                + point("cloud_upload", "It sends the copy away", "To a second disk, a NAS or storage on the internet.")
                + point("fact_check", "It checks the copy", "Dash can fetch a copy again and prove that it opens.") + "</ul>"
                + OpsUi.callout("plain", "timer", "<span>The setup has seven short steps. A folder or S3 storage takes a few minutes; Google Drive takes a little longer. You can stop at any time and continue later.</span>")
                + nav(null, forward("where", "Start"));
    }

    /** The three places as cards. {@code links}: each card opens the next step; otherwise they are radio buttons of the settings form. */
    static String places(String current, boolean links) {
        String[][] all = {{"folder", "hard_drive", "Folder or NAS", "Easiest, if you have a second disk", "A second disk or a NAS in your network.", "A path this server may write to. Protects you from a broken disk, but not from fire or theft in the same house."},
                {"s3", "database", "S3 storage", "Best for most servers", "Storage on the internet, for example Backblaze B2 or Cloudflare R2.", "An account at a provider. The first 10 GB are free at some. Also works at rented game servers."},
                {"drive", "add_to_drive", "Google Drive", "Works with gmail.com", "Your own Google Drive.", "A Google account. A private one has 15 GB for free, shared with Gmail and Photos. You make a few clicks at Google once."}};
        StringBuilder b = new StringBuilder("<div class=\"og-places\"").append(links ? "" : " role=\"radiogroup\" aria-label=\"Where do the backups go?\"").append(">");
        for (String[] p : all) {
            boolean on = p[0].equals(current);
            String tone = "s3".equals(p[0]) ? "ok" : "info";
            String inner = "<span class=\"og-pi\">" + M3.icon(p[1], 26) + "</span><b>" + M3.esc(p[2]) + "</b>" + (links ? M3.chip(p[3], tone) : "") + "<span>" + M3.esc(p[4]) + "</span>"
                    + (links ? "<span class=\"og-need\"><b>You need</b><span>" + M3.esc(p[5]) + "</span></span><span class=\"og-go\"><span>" + (on ? "Continue with this" : "Choose") + "</span>" + M3.icon("arrow_forward", 20) + "</span>" : "");
            if (links) {
                b.append("<a class=\"og-place").append(on ? " on" : "").append("\" href=\"").append(href("details")).append("&amp;target=").append(p[0]).append("\" data-m3-soft>").append(inner).append("</a>");
            } else {
                b.append("<label class=\"og-place\"><input type=\"radio\" name=\"target\" value=\"").append(p[0]).append("\"").append(on ? " checked" : "").append(">").append(inner).append("</label>");
            }
        }
        return b.append("</div>").toString();
    }

    private static String where(Model m) {
        return places(m.settings().target(), true)
                + OpsUi.callout("plain", "lightbulb", "<span>Not sure? Take S3 storage at Backblaze B2 or Cloudflare R2. It works everywhere, and the next step shows every button.</span>") + nav("why", "");
    }

    private static String chosen(Model m) {
        String t = target(m.target());
        return t != null ? t : m.settings().target();
    }

    private static String detailsTitle(Model m) {
        return switch (chosen(m)) {
            case OffsiteSettings.TARGET_FOLDER -> "Connect a folder or NAS";
            case OffsiteSettings.TARGET_S3 -> "Connect S3 storage";
            case OffsiteSettings.TARGET_DRIVE -> "Connect Google Drive";
            default -> STEPS[2][3];
        };
    }

    private static String details(Model m) {
        OffsiteSettings s = m.settings();
        OffsiteStore store = m.service().store();
        String t = chosen(m);
        String save = nav("where", M3.button("filled", "arrow_forward", "Save and continue", null));
        return switch (t) {
            case OffsiteSettings.TARGET_FOLDER -> form("/save", "details", carry(s, "target", "folder_path") + hidden("target", t) + OffsiteHowTo.folder(s) + save);
            case OffsiteSettings.TARGET_S3 -> {
                String p = provider(m.provider());
                String stored = OffsiteHowTo.providerOf(s.s3Endpoint());
                yield form("/save", "details", carry(s, "target", "s3_endpoint", "s3_region", "s3_bucket", "s3_path_style") + hidden("target", t)
                        + OffsiteHowTo.s3(s, store.hasSecret(OffsiteStore.S3_SECRET), p != null ? p : stored != null ? stored : "b2") + save);
            }
            case OffsiteSettings.TARGET_DRIVE -> OffsiteSettings.WAY_GOOGLE.equals(driveWay(m)) ? google(m) : OffsiteHowTo.ways(OffsiteSettings.WAY_SERVICE) + form("/save", "details", carry(s, "target", "drive_folder_id", "drive_way") + hidden("target", t) + hidden("drive_way", OffsiteSettings.WAY_SERVICE)
                    + OffsiteHowTo.drive(s, store.hasSecret(OffsiteStore.DRIVE_KEY), m.service().driveEmail()) + save);
            default -> OpsUi.empty("cloud", "Choose a place first", "The instructions depend on where the copies go.", forward("where", "Choose a place"));
        };
    }

    /** The numbered steps are only on the page while nothing is connected. */
    private static String detailsSub(Model m) {
        if (OffsiteSettings.TARGET_DRIVE.equals(m.target()) && OffsiteSettings.WAY_GOOGLE.equals(driveWay(m))) {
            DriveAccount.View v = m.service().driveAccount().view();
            return v.waiting() ? "One more step, at Google." : v.lost() ? "The copies wait until it works again." : v.connected() ? "Nothing more to do here." : STEPS[2][4];
        }
        return STEPS[2][4];
    }

    private static String driveWay(Model m) {
        String w = way(m.way());
        return w != null ? w : m.settings().driveWay();
    }

    private static String button(String route, String html) {
        return "<form action=\"" + PAGE + route + "\" method=\"post\">" + html + "</form>";
    }

    /** Sign in with Google: exactly one of "enter the code", "connected", "connect again" and the instructions. */
    private static String google(Model m) {
        DriveAccount.View v = m.service().driveAccount().view();
        if (v.waiting()) {
            return OffsiteHowTo.googleWaiting(v, m.now(), button("/google/cancel", M3.button("ghost", "close", "Cancel", null)));
        }
        StringBuilder b = new StringBuilder(OffsiteHowTo.ways(OffsiteSettings.WAY_GOOGLE));
        if (!v.error().isEmpty()) {
            b.append(OpsUi.callout("err", "error", "<span>" + M3.esc(v.error()) + "</span>"));
        }
        if (v.connected() && !v.lost()) {
            return b + OffsiteHowTo.googleConnected(v, button("/google/disconnect", M3.button("ghost", "link_off", "Disconnect", M3.confirm("link_off", "Disconnect Google Drive?",
                    "Dash forgets the account and gives the permission back to Google. New copies stop. The copies in your Drive stay there.", "Disconnect", true))))
                    + form("/save", "details", carry(m.settings(), "target", "drive_way") + hidden("target", OffsiteSettings.TARGET_DRIVE) + hidden("drive_way", OffsiteSettings.WAY_GOOGLE)
                            + nav("where", M3.button("filled", "arrow_forward", "Save and continue", null)));
        }
        if (v.lost()) {
            return b + OpsUi.callout("warn", "link_off", "<div><b>Google has ended the connection</b><ul class=\"og-adv\">" + items(OffsiteAdvice.lost()) + "</ul></div>")
                    + form("/google/connect", "google", OffsiteHowTo.googleAgain())
                    + OpsUi.details("list_alt", "Show all steps", "For a new project or another client.", false, form("/google/connect", "google", OffsiteHowTo.googleRows(v.client()))) + nav("where", "");
        }
        return b + form("/google/connect", "google", OffsiteHowTo.googleRows(v.client())) + nav("where", "");
    }

    private static String items(List<String> texts) {
        StringBuilder b = new StringBuilder();
        for (String t : texts) {
            b.append("<li>").append(M3.esc(t)).append("</li>");
        }
        return b.toString();
    }

    private static String passphrase(Model m) {
        String facts = "<ul class=\"og-points three\">" + point("lock", "What it does", "Nobody can open a copy without the passphrase: not the provider, not a thief, not Dash.")
                + point("warning", "If you lose it", "All copies are worthless. Nobody can bring the passphrase back, also not the makers of Dash.")
                + point("bookmark", "Where to keep it", "In a password manager or on paper, not only on this server. When the server is gone, you need it.") + "</ul>";
        if (m.passphraseReady()) {
            return facts + OpsUi.li("fingerprint", "The passphrase is set", "<span>Key fingerprint</span> <code>" + M3.esc(m.service().store().meta("fingerprint")) + "</code>", M3.chip("Set", "ok"))
                    + nav("details", forward("plan", "Continue"));
        }
        return facts + form("/passphrase", "passphrase", "<div class=\"og-f2\">" + OffsiteView.passField("passphrase", "Passphrase (12 characters or more)") + OffsiteView.passField("passphrase2", "Repeat the passphrase") + "</div>"
                + "<div class=\"og-act\" data-of-suggest hidden>" + M3.button("tonal", "casino", "Suggest a strong one", "type=\"button\" data-of-make") + "<div class=\"og-cmd\" data-of-made hidden><code data-i18n-skip></code><button type=\"button\" class=\"ops-iconbtn\" data-ops-copy=\"\" aria-label=\"Copy\" title=\"Copy\">"
                + M3.icon("content_copy") + "</button></div></div><p class=\"og-small\">A sentence of several words is a good passphrase. Write it down now, before you continue.</p>"
                + OffsiteView.storedCheck() + nav("details", M3.button("filled", "arrow_forward", "Save and continue", null)));
    }

    private static String plan(Model m) {
        OffsiteSettings s = m.settings();
        boolean fresh = !s.enabled() && !m.checked();
        long size = m.service().newestBackupBytes();
        boolean after = !OffsiteSettings.MODE_INTERVAL.equals(s.mode());
        String when = "<div class=\"og-box\"><h3>When should Dash send a copy?</h3>" + radio("mode", OffsiteSettings.MODE_AFTER, after, "After every backup", "Suggested. The copy is never older than your newest backup.")
                + radio("mode", OffsiteSettings.MODE_INTERVAL, !after, "Every few hours", "Only the newest backup. Good when backups are made very often or the line is slow.")
                + "<div data-of-hours>" + OpsUi.field("Hours between uploads", OffsiteHowTo.input("interval_hours", String.valueOf(s.intervalHours()), "type=\"number\" min=\"1\" max=\"168\"")) + "</div></div>";
        String keep = "<div class=\"og-box\"><h3>How many copies should stay there?</h3>" + OpsUi.field("Newest copies to keep (0 = all)", OffsiteHowTo.input("keep_last", String.valueOf(s.keepLast()), "type=\"number\" min=\"0\" max=\"365\" data-of-keep"))
                + "<p class=\"og-small\">7 is a good number: with one backup a day you can go back a whole week. Dash deletes older copies.</p>"
                + (size > 0 ? "<p class=\"og-est\" data-of-est=\"" + size + "\"><span>" + estimate(size, s.keepLast()) + "</span></p>" : "") + "</div>";
        String test = "<div class=\"og-box\"><h3>Should Dash test the copies?</h3>" + OffsiteView.toggle("test_enabled", fresh || s.testEnabled(), "Test the newest copy every week", "Suggested. Dash fetches a copy, opens it in a temporary folder and tells you when something is wrong. Your live server is not touched.") + "</div>";
        String none = size > 0 ? "" : OpsUi.callout("warn", "inventory_2", "<div><span>There is no backup on this server yet. Choose a backup schedule first, or Dash has nothing to send.</span><div class=\"og-act\">" + M3.linkButton("tonal", "schedule", "Open the backup schedule", "/settings?hl=backup-schedule", null) + "</div></div>");
        return none + form("/save", "plan", carry(s, "mode", "interval_hours", "keep_last", "test_enabled") + "<div class=\"og-grid3\">" + when + keep + test + "</div>"
                + nav("passphrase", M3.button("filled", "arrow_forward", "Save and continue", null)));
    }

    static String estimate(long size, int keep) {
        return keep <= 0 ? "Your newest backup is " + OpsUi.bytes(size) + ". Without a limit the space grows with every backup."
                : "Your newest backup is " + OpsUi.bytes(size) + ". " + keep + " copies need about " + OpsUi.bytes(size * keep) + ".";
    }

    private static String radio(String name, String value, boolean on, String label, String text) {
        return "<label class=\"og-radio\"><input type=\"radio\" name=\"" + name + "\" value=\"" + value + "\"" + (on ? " checked" : "") + "><span><b>" + M3.esc(label) + "</b><small>" + M3.esc(text) + "</small></span></label>";
    }

    private static String test(Model m) {
        String problem = m.service().targetProblem(m.settings());
        if (problem != null) {
            return OpsUi.empty("link_off", "The place is not connected yet", M3.esc(problem), forward(m.settings().target().isEmpty() ? "where" : "details", "Connect the place")) + nav("plan", "");
        }
        OffsiteService.Check c = m.service().lastCheck();
        StringBuilder b = new StringBuilder("<div class=\"og-try\"><div><b>" + M3.esc(m.settings().targetLabel()) + "</b><span class=\"og-small\" data-i18n-skip>" + M3.esc(place(m.settings())) + "</span></div>")
                .append("<form action=\"" + PAGE + "/check\" method=\"post\" data-of-busy>" + hidden("guide", "test") + M3.button(c != null && c.ok() ? "tonal" : "filled", "network_check", c == null ? "Test the connection" : "Test again", null) + "</form></div>");
        if (c != null) {
            b.append(OpsUi.callout(c.ok() ? "ok" : "err", c.ok() ? "check_circle" : "error", "<div><b>" + (c.ok() ? "The connection works" : "The connection does not work yet") + "</b><div>"
                    + (c.ok() ? "Dash can write, read and delete there." : "Nothing is broken on your server. Follow the hints and test again.") + "</div></div>"));
            if (!c.ok()) {
                List<String> advice = OffsiteAdvice.of(m.settings(), c.message());
                b.append(adviceBox(advice.isEmpty() ? List.of("Compare every field with what the provider shows. The technical message below names the cause.") : advice));
            }
            if (!c.ok() && OffsiteSettings.TARGET_DRIVE.equals(m.settings().target()) && !m.settings().googleAccount() && !m.service().driveEmail().isEmpty()) {
                b.append(OpsUi.li("alternate_email", "Address of the service account", "<b data-i18n-skip>" + M3.esc(m.service().driveEmail()) + "</b>",
                        "<button type=\"button\" class=\"ops-iconbtn\" data-ops-copy=\"" + M3.esc(m.service().driveEmail()) + "\" aria-label=\"Copy the address\" title=\"Copy the address\">" + M3.icon("content_copy") + "</button>"));
            }
            b.append(OpsUi.details("code", "Technical message", null, false, "<code class=\"og-tech\">" + M3.esc(c.message()) + "</code>"));
            if (!c.ok()) {
                b.append("<div class=\"og-act\">" + M3.linkButton("tonal", "edit", "Change the connection", href("details"), "data-m3-soft") + "</div>");
            }
        }
        return b + nav("plan", c != null && c.ok() ? forward("on", "Continue") : "");
    }

    private static String place(OffsiteSettings s) {
        return switch (s.target()) {
            case OffsiteSettings.TARGET_FOLDER -> s.folderPath();
            case OffsiteSettings.TARGET_S3 -> s.s3Bucket() + " \u00b7 " + s.s3Endpoint();
            case OffsiteSettings.TARGET_DRIVE -> s.googleAccount() ? DriveTarget.FOLDER_NAME : s.driveFolderId();
            default -> "";
        };
    }

    private static String row(String icon, boolean ok, String title, String valueHtml, String step) {
        return OpsUi.li(icon, M3.esc(title), valueHtml, (ok ? "" : M3.chip("Missing", "warn")) + M3.linkButton("ghost", "edit", "Change", href(step), "data-m3-soft"));
    }

    private static String on(Model m) {
        OffsiteSettings s = m.settings();
        boolean ready = m.placeReady() && m.passphraseReady();
        String list = OpsUi.list(row("cloud", m.placeReady(), "Place", "<span>" + M3.esc(s.targetLabel()) + "</span> <span data-i18n-skip>" + M3.esc(place(s)) + "</span>", "details"),
                row("key", m.passphraseReady(), "Passphrase", "<span>" + (m.passphraseReady() ? "Set, and you keep a copy of it" : "No passphrase yet") + "</span>", "passphrase"),
                row("schedule", true, "How often", "<span>" + (OffsiteSettings.MODE_INTERVAL.equals(s.mode()) ? "Every " + s.intervalHours() + " hours" : "After every backup") + "</span> &middot; <span>" + (s.keepLast() == 0 ? "Keep all copies" : "Keep the newest " + s.keepLast()) + "</span>", "plan"),
                row("network_check", m.checked(), "Connection test", "<span>" + (m.checked() ? "The connection works" : "Not tested yet") + "</span>", "test"));
        if (s.enabled()) {
            return list + OpsUi.callout("ok", "check_circle", "<span>Offsite copies are on.</span>") + nav("test", M3.linkButton("filled", "arrow_forward", "Go to the overview", PAGE, "data-m3-soft"));
        }
        boolean backup = m.service().newestBackupBytes() > 0;
        String button = M3.button("filled", "rocket_launch", backup ? "Switch on and send the first copy" : "Switch on", ready ? null : "disabled");
        return list + (ready && !m.checked() ? OpsUi.callout("warn", "network_check", "<span>The connection was not tested since the last start of the server. Test it first, then you know that the copies arrive.</span>") : "")
                + form("/save", "on", carry(s, "enabled") + hidden("enabled", "1") + hidden("first_upload", "1") + nav("test", button));
    }

    // ------------------------------------------------------------------ texts for the translation list

    private static final Pattern NODE = Pattern.compile(">([^<>]+)<|(?:placeholder|title|aria-label)=\"([^\"]+)\"");

    /** The visible texts of a piece of markup, without icon names, commands and values. */
    static List<String> textNodes(String html) {
        String clean = html.replaceAll("(?s)<(code|textarea)[^>]*>.*?</\\1>", "").replaceAll("<span class=\"material-symbols-rounded\"[^>]*>[^<]*</span>", "").replaceAll("<span class=\"og-n\"[^>]*>[^<]*</span>", "");
        Set<String> out = new LinkedHashSet<>();
        Matcher m = NODE.matcher(clean);
        while (m.find()) {
            String t = M3Text.unescape((m.group(1) == null ? m.group(2) : m.group(1)).trim());
            if (t.length() > 1 && t.matches(".*[A-Za-z]{2}.*") && !t.matches("https?://\\S*|\\{ .*|[a-z0-9-]+")) {
                out.add(t);
            }
        }
        return new ArrayList<>(out);
    }

    static List<String> texts() {
        Set<String> out = new LinkedHashSet<>();
        for (String[] s : STEPS) {
            out.add(s[2]);
            out.add(s[3]);
            out.add(s[4]);
        }
        out.addAll(textNodes(why() + places("s3", true)));
        out.addAll(OffsiteHowTo.texts());
        out.addAll(List.of("Connect a folder or NAS", "Connect S3 storage", "Connect Google Drive", "Close the guide", "Setup steps", "Back", "Start", "Continue", "Save and continue", "What to do now",
                "All settings on one page", "Without the guide, for people who know what to enter.", "Choose a place first", "The instructions depend on where the copies go.",
                "Not sure? Take S3 storage at Backblaze B2 or Cloudflare R2. It works everywhere, and the next step shows every button.",
                "What it does", "Nobody can open a copy without the passphrase: not the provider, not a thief, not Dash.", "If you lose it", "All copies are worthless. Nobody can bring the passphrase back, also not the makers of Dash.",
                "Where to keep it", "In a password manager or on paper, not only on this server. When the server is gone, you need it.", "The passphrase is set", "Suggest a strong one",
                "A sentence of several words is a good passphrase. Write it down now, before you continue.", "When should Dash send a copy?", "After every backup", "Suggested. The copy is never older than your newest backup.",
                "Every few hours", "Only the newest backup. Good when backups are made very often or the line is slow.", "Hours between uploads", "How many copies should stay there?", "Newest copies to keep (0 = all)",
                "7 is a good number: with one backup a day you can go back a whole week. Dash deletes older copies.", "Should Dash test the copies?", "Test the newest copy every week",
                "Suggested. Dash fetches a copy, opens it in a temporary folder and tells you when something is wrong. Your live server is not touched.",
                "There is no backup on this server yet. Choose a backup schedule first, or Dash has nothing to send.", "Open the backup schedule", "The place is not connected yet", "Connect the place",
                "Test the connection", "Test again", "The connection works", "The connection does not work yet", "Dash can write, read and delete there.", "Nothing is broken on your server. Follow the hints and test again.",
                "Compare every field with what the provider shows. The technical message below names the cause.", "Technical message", "Change the connection", "Change", "Place", "Set, and you keep a copy of it",
                "How often", "Keep all copies", "Connection test", "Not tested yet", "Offsite copies are on.", "Go to the overview", "Switch on and send the first copy", "Switch on",
                "The connection was not tested since the last start of the server. Test it first, then you know that the copies arrive.", "Offsite copies are on. The next backup is copied by itself.", "Copy", "Copy the address",
                "One more step, at Google.", "The copies wait until it works again.", "Nothing more to do here.",
                "Cancel", "Disconnect", "Disconnect Google Drive?", "Dash forgets the account and gives the permission back to Google. New copies stop. The copies in your Drive stay there.",
                "Google has ended the connection", "Show all steps", "For a new project or another client.", "The code is valid for {0} more minutes.", "Google answered. One moment.",
                "The sign-in was refused at Google. Nothing was connected.", "The code is no longer valid. Get a new one.", "The access to Google Drive was not ticked. Start again and allow it.",
                "Google does not accept the client (invalid_client). Its type must be \"TVs and Limited Input devices\", and ID and secret must belong together.",
                "This project only allows accounts of its own organisation (org_internal). Choose \"External\" as audience.", "The administrator of this Google Workspace account does not allow it (admin_policy_enforced).",
                "Google does not allow access to Drive for this client (invalid_scope).", "Google received too many requests (rate_limit_exceeded). Wait a few minutes.",
                "This is not a client ID. It ends in .apps.googleusercontent.com.", "This is not a client secret. Copy it from the window \"OAuth client created\".",
                "A sign-in is already waiting. Finish it or cancel it first.", "Confirm that the app is \"In production\". Otherwise Google ends the connection after 7 days.",
                "Google Drive is disconnected. The copies stay in your Drive.", "Google Drive is disconnected here, but Google did not confirm it. Remove the access in your Google account under \"Third-party apps and services\".",
                "Connect Google Drive first.", "Google has ended the connection. Connect Google Drive again.", "The connection could not be saved.",
                "Found the id of the folder.", "The key is fine. Now share the drive with this address.", "This is not the key of a service account. Choose the .json file that Google saved in step 4.", "This file is too large for a key."));
        return new ArrayList<>(out);
    }

    /** Undoes {@link M3#esc} for the translation list. */
    private static final class M3Text {
        static String unescape(String s) {
            return s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&");
        }
    }
}
