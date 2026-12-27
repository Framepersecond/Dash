package dash.offsite;

import dash.ops.OpsUi;
import dash.web.M3;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Markup of the offsite backups page: a health hero, the protection pipeline, the restore test as a readable flow,
 * run-now actions, the upload queue, then the passphrase and the settings across the full width. The guided setup is
 * {@link OffsiteGuide}. Routes and field names are unchanged.
 */
final class OffsiteView {
    private static final String PAGE = OffsiteModule.PAGE;
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC);

    private OffsiteView() {
    }

    record Model(Map<String, Object> st, OffsiteSettings settings, boolean admin, boolean s3Secret, boolean driveKey, DriveAccount.View drive, long now) {
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object o) {
        return o instanceof Map<?, ?> m ? (Map<String, Object>) m : null;
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    private static long num(Object o) {
        return o instanceof Number n ? n.longValue() : 0;
    }

    private static String time(Object millis) {
        return num(millis) > 0 ? M3.esc(STAMP.format(Instant.ofEpochMilli(num(millis)))) : "never";
    }

    static String body(Model m) {
        Map<String, Object> st = m.st();
        String activity = str(st.get("activity"));
        StringBuilder b = new StringBuilder();
        if (!activity.isEmpty()) {
            b.append("<div data-of-activity>").append(OpsUi.callout("primary", "sync", M3.esc(activity) + "... reload this page to see the result.")).append("</div>");
        }
        b.append(hero(m));
        boolean lost = m.settings().googleAccount() && m.drive().lost();
        if (m.admin() && lost) {
            b.append(OpsUi.callout("warn", "link_off", "<div><b>Google has ended the connection</b><div>Connect Google Drive again. The backups wait and are sent afterwards.</div><div class=\"og-act of-again\">"
                    + M3.linkButton("filled", "link", "Connect again", PAGE + "?step=details&target=drive&way=google", "data-m3-soft") + "</div></div>"));
        }
        Map<String, Object> up = map(st.get("lastUpload"));
        if (m.admin() && !lost && up != null && Boolean.FALSE.equals(up.get("ok"))) {
            b.append(OffsiteGuide.adviceBox(OffsiteAdvice.of(m.settings(), str(up.get("message")))));
        }
        b.append("<div class=\"of-two of-top\">").append(pipelineCard(m)).append(testCard(m)).append("</div>").append(queueCard(st)).append(m.admin() ? runCard() : "");
        if (m.admin()) {
            b.append(passphraseCard(st)).append(settingsCard(m));
        } else {
            b.append(OpsUi.callout(null, "lock", "Only the main admin can change the offsite settings, the passphrase and the credentials."));
        }
        return b.append(recoveryCard()).toString();
    }

    // ------------------------------------------------------------------ hero

    private static String hero(Model m) {
        Map<String, Object> st = m.st();
        boolean on = Boolean.TRUE.equals(st.get("enabled"));
        boolean ready = Boolean.TRUE.equals(st.get("configured"));
        Map<String, Object> up = map(st.get("lastUpload"));
        Map<String, Object> t = map(st.get("lastTest"));
        boolean upFail = up != null && Boolean.FALSE.equals(up.get("ok"));
        boolean testFail = t != null && Boolean.FALSE.equals(t.get("pass")) && !Boolean.TRUE.equals(t.get("skipped"));
        String tone;
        String title;
        String icon;
        String sub;
        if (!on) {
            tone = "neutral";
            icon = "cloud_off";
            title = "Offsite copies are off";
            sub = "Encrypted copies outside this machine protect you when the machine itself is lost. Set a passphrase and a place, then switch it on.";
        } else if (!ready) {
            tone = "warn";
            icon = "cloud_alert";
            title = "Offsite copies are not ready";
            sub = str(st.get("problem")).isEmpty() ? "The target is not set up completely." : M3.esc(str(st.get("problem")));
        } else if (upFail || testFail) {
            tone = "err";
            icon = "cloud_alert";
            title = upFail ? "The last upload failed" : "The restore test failed";
            sub = upFail ? M3.esc(str(up.get("message"))) : "Your offsite copy may be unusable. Run the test again after checking the target.";
        } else if (up == null) {
            tone = "primary";
            icon = "cloud_sync";
            title = "Waiting for the first upload";
            sub = "Offsite copies are on. The next backup is copied to " + M3.esc(str(st.get("targetLabel"))) + ".";
        } else {
            tone = "ok";
            icon = "cloud_done";
            title = "Offsite copies are healthy";
            sub = "Backups are encrypted here, then copied to " + M3.esc(str(st.get("targetLabel"))) + (str(st.get("targetDetail")).isEmpty() ? "" : " (" + M3.esc(str(st.get("targetDetail"))) + ")") + ".";
        }
        Map<String, Object> remote = map(st.get("remote"));
        String facts = OpsUi.fact("Last upload", up == null ? "none" : OpsUi.ago(num(up.get("time")), m.now()))
                + OpsUi.fact("Copies offsite", remote == null ? str(st.get("uploaded")) + " uploaded" : remote.get("count") + " (" + OpsUi.bytes(num(remote.get("bytes"))) + ")")
                + OpsUi.fact("Restore test", t == null ? "never" : Boolean.TRUE.equals(t.get("skipped")) ? "skipped" : Boolean.TRUE.equals(t.get("pass")) ? "Passed " + OpsUi.ago(num(t.get("time")), m.now()) : "failed")
                + OpsUi.fact("Keeps", num(st.get("keepLast")) == 0 && num(st.get("keepDays")) == 0 ? "everything" : "last " + st.get("keepLast") + (num(st.get("keepDays")) > 0 ? " + " + st.get("keepDays") + " days" : ""));
        String chips = OpsUi.hchip(on ? "toggle_on" : "toggle_off", on ? "On" : "Off") + OpsUi.hchip("lock", Boolean.TRUE.equals(st.get("passphraseSet")) ? "Encrypted" : "No passphrase");
        String art = OpsUi.artNodes(new String[][] {{"inventory_2", on ? "done" : "off"}, {"lock", !on ? "off" : Boolean.TRUE.equals(st.get("passphraseSet")) ? "done" : "warn"},
                {"cloud_upload", !on ? "off" : up == null ? "off" : upFail ? "fail" : "done"}, {"fact_check", !on ? "off" : t == null ? "off" : testFail ? "fail" : Boolean.TRUE.equals(t.get("pass")) ? "done" : "off"}});
        return OpsUi.hero(tone, 12, chips, icon, "Offsite backups", title, sub, facts, m.admin() ? M3.linkButton("tonal", "explore", "Open the setup guide", PAGE + "?step=" + (on ? "why" : "where"), "data-m3-soft") : null, art);
    }

    // ------------------------------------------------------------------ pipeline

    private static String pipelineCard(Model m) {
        Map<String, Object> st = m.st();
        boolean on = Boolean.TRUE.equals(st.get("enabled"));
        boolean pass = Boolean.TRUE.equals(st.get("passphraseSet"));
        Map<String, Object> up = map(st.get("lastUpload"));
        Map<String, Object> t = map(st.get("lastTest"));
        List<OpsUi.Step> steps = new ArrayList<>();
        steps.add(OpsUi.Step.of(on ? "done" : "skip", "Backup", "Made by the backup schedule").icon("inventory_2"));
        steps.add(OpsUi.Step.of(!on ? "skip" : pass ? "done" : "warn", "Encrypt", pass ? "With your passphrase" : "No passphrase yet").icon("lock"));
        steps.add(OpsUi.Step.of(!on ? "skip" : up == null ? "todo" : Boolean.TRUE.equals(up.get("ok")) ? "done" : "fail", "Copy offsite",
                up == null ? "Not yet" : Boolean.TRUE.equals(up.get("ok")) ? OpsUi.ago(num(up.get("time")), m.now()) : "Failed").icon("cloud_upload"));
        boolean testOk = t != null && Boolean.TRUE.equals(t.get("pass"));
        boolean testBad = t != null && !testOk && !Boolean.TRUE.equals(t.get("skipped"));
        steps.add(OpsUi.Step.of(!on ? "skip" : testOk ? "done" : testBad ? "fail" : "todo", "Restore test",
                t == null ? "Never run" : testOk ? "Passed " + OpsUi.ago(num(t.get("time")), m.now()) : testBad ? "Failed" : "Skipped").icon("fact_check"));
        String note = "<div class=\"ops-note\">Backups are encrypted on this server with your passphrase before they leave it. A restore test downloads the newest copy and proves it can be opened.</div>";
        return OpsUi.card("conversion_path", "How a backup is protected", on ? M3.chip("On", "ok") : M3.chip("Off", "neutral"), OpsUi.steps(steps, true) + note);
    }

    // ------------------------------------------------------------------ restore test

    private static String testCard(Model m) {
        Map<String, Object> st = m.st();
        Map<String, Object> t = map(st.get("lastTest"));
        boolean enabled = Boolean.TRUE.equals(st.get("testEnabled"));
        StringBuilder b = new StringBuilder();
        if (t == null) {
            b.append(OpsUi.empty("fact_check", "No restore test yet", "Switch the automatic test on in the settings or press Test now.", null));
        } else {
            boolean pass = Boolean.TRUE.equals(t.get("pass"));
            boolean skipped = Boolean.TRUE.equals(t.get("skipped"));
            b.append(OpsUi.callout(pass ? "ok" : skipped ? null : "err", pass ? "check_circle" : skipped ? "info" : "error",
                    pass ? "The offsite copy can be restored. Tested " + time(t.get("time")) + " in " + t.get("durationMs") + " ms (" + M3.esc(str(t.get("trigger"))) + ")."
                            : skipped ? "The test was skipped: " + time(t.get("time")) : "The restore test FAILED " + time(t.get("time")) + ". Your offsite copy may be unusable."));
            if (!str(t.get("object")).isEmpty()) {
                b.append("<div class=\"ops-note\">Object: <code>").append(M3.esc(str(t.get("object")))).append("</code></div>");
            }
            if (t.get("steps") instanceof List<?> raw && !raw.isEmpty()) {
                List<OpsUi.Step> steps = new ArrayList<>();
                boolean failed = false;
                for (Object o : raw) {
                    Map<String, Object> s = map(o);
                    if (s == null) {
                        continue;
                    }
                    boolean ok = Boolean.TRUE.equals(s.get("ok"));
                    steps.add(OpsUi.Step.of(ok ? "done" : "fail", M3.esc(str(s.get("name"))), M3.esc(str(s.get("detail")))));
                    failed |= !ok;
                }
                b.append(OpsUi.details(failed ? "rule" : "checklist", "What was checked", steps.size() + (steps.size() == 1 ? " step" : " steps"), failed, OpsUi.steps(steps, false)));
            }
        }
        if (enabled && st.get("nextTestAt") instanceof Number n) {
            b.append("<div class=\"ops-note\">Next automatic test: ").append(time(n)).append(" (").append(OpsUi.in(n.longValue(), m.now())).append(")</div>");
        }
        return OpsUi.card("fact_check", "Restore test", enabled ? M3.chip("Automatic: every " + st.get("testIntervalDays") + " day(s)", "ok") : M3.chip("Automatic: off", "neutral"), b.toString());
    }

    private static String queueCard(Map<String, Object> st) {
        List<?> items = st.get("queue") instanceof List<?> l ? l : List.of();
        if (items.isEmpty()) {
            return "";
        }
        StringBuilder b = new StringBuilder();
        for (Object o : items) {
            Map<String, Object> i = map(o);
            if (i == null) {
                continue;
            }
            boolean gaveUp = Boolean.TRUE.equals(i.get("gaveUp"));
            long attempts = num(i.get("attempts"));
            String sub = attempts == 0 ? "Waiting for its turn" : "Failed " + attempts + " time(s): " + M3.esc(str(i.get("lastError"))) + (gaveUp ? "" : " &middot; next try " + time(i.get("nextAt")));
            b.append(OpsUi.li("schedule_send", M3.esc(str(i.get("backup"))), sub, M3.chip(gaveUp ? "Given up" : attempts == 0 ? "Queued" : "Retrying", gaveUp ? "err" : attempts == 0 ? "info" : "warn")));
        }
        return OpsUi.card("schedule_send", "Upload queue", M3.chip(items.size() + " waiting", "neutral"), "<div class=\"ops-list\">" + b + "</div>");
    }

    // ------------------------------------------------------------------ run now, passphrase, recovery

    private static String tile(String path, String kind, String icon, String label, String text) {
        return "<form action=\"" + PAGE + path + "\" method=\"post\" class=\"of-tile\" data-of-busy><div class=\"ops-note\">" + text + "</div><div class=\"of-tile-t\">" + M3.button(kind, icon, label, null) + "</div></form>";
    }

    private static String runCard() {
        return OpsUi.card("play_circle", "Run now", null, "<div class=\"of-tiles\">"
                + tile("/upload", "filled", "cloud_upload", "Upload newest backup now", "Copies the newest backup to the target.")
                + tile("/test", "tonal", "fact_check", "Test now", "Downloads the newest offsite backup, decrypts it, unpacks it into a temporary folder and checks it; the live server is not touched.")
                + tile("/check", "outline", "network_check", "Check target", "Writes, reads back and deletes a tiny test object.") + "</div>");
    }

    static String passField(String name, String label) {
        return OpsUi.field(label, "<input name=\"" + name + "\" type=\"password\" autocomplete=\"new-password\" minlength=\"12\" maxlength=\"256\" required>");
    }

    static String storedCheck() {
        return OpsUi.check("stored", false, false, "I stored my passphrase elsewhere (password manager or paper), not only on this server.", null).replace("name=\"stored\" value=\"1\"", "name=\"stored\" value=\"1\" required");
    }

    static String passphraseCard(Map<String, Object> st) {
        boolean set = Boolean.TRUE.equals(st.get("passphraseSet"));
        StringBuilder f = new StringBuilder("<form action=\"" + PAGE + "/passphrase\" method=\"post\" autocomplete=\"off\" class=\"ops-form\">");
        f.append("<div class=\"og-f2\">").append(passField("passphrase", set ? "New passphrase" : "Passphrase (12 characters or more)")).append(passField("passphrase2", "Repeat the passphrase")).append("</div>").append(storedCheck());
        if (set) {
            f.append(OpsUi.check("replace", false, false, "Replace the current passphrase. Older offsite backups stay encrypted with the old one and need it to be opened.", null));
        }
        f.append("<div>").append(M3.button("filled", "key", set ? "Replace passphrase" : "Save passphrase", null)).append("</div></form>");
        String text = "<div class=\"ops-sub\">The passphrase protects every offsite backup. It is stored encrypted in this panel and is never shown again. <b>Without it the offsite backups cannot be opened</b>, by this panel or by anybody else. Keep a copy in a password manager or on paper, outside this server.</div>";
        String state = set ? OpsUi.li("fingerprint", "Key fingerprint", "<code style=\"user-select:all\">" + M3.esc(str(st.get("fingerprint"))) + "</code> &middot; compare it with the note you made", null)
                : OpsUi.li("key_off", "No passphrase yet", "Set one before switching offsite backups on.", null);
        return OpsUi.card("key", "Passphrase", set ? M3.chip("Set", "ok") : M3.chip("Missing", "warn"),
                "<div class=\"of-pass\"><div class=\"ops-stack\">" + text + "</div><div class=\"ops-stack\">" + state + (set ? OpsUi.details("key", "Change the passphrase", null, false, f.toString()) : f.toString()) + "</div></div>");
    }

    static String recoveryCard() {
        String body = "<div class=\"ops-sub\">Offsite files end in <code>.zip.dbe</code>. You can open them without this panel: download the single-file decryptor, install any Java 11 or newer, and run:</div>"
                + "<pre class=\"of-code\"><code>java Decrypt.java backup_2026-01-01_12-00-00-000.zip.dbe \"your passphrase\"</code></pre>"
                + "<div class=\"ops-note\">The result is the normal backup .zip. Use <code>-</code> instead of the passphrase to be asked on the console, or set <code>DASH_OFFSITE_PASSPHRASE</code>.</div>"
                + "<div>" + M3.linkButton("tonal", "download", "Download Decrypt.java", PAGE + "/decrypt-tool", "download") + "</div>";
        return "<div class=\"ops-card of-recover\">" + OpsUi.details("lock_open", "Recover without this panel", null, false, body) + "</div>";
    }

    // ------------------------------------------------------------------ settings

    private static String input(String name, String value, String attrs) {
        return OffsiteHowTo.input(name, value, attrs);
    }

    /** An on/off setting: the switch mirrors a hidden check box, so the form posts {@code name=1} or nothing, as before. */
    static String toggle(String name, boolean on, String label, String small) {
        return "<div class=\"of-sw\" data-hl=\"" + name + "\"><input type=\"checkbox\" name=\"" + name + "\" value=\"1\" tabindex=\"-1\" aria-hidden=\"true\"" + (on ? " checked" : "") + ">" + M3.switchButton(on, label, "data-m3-checkbox", false)
                + "<span><b>" + M3.esc(label) + "</b>" + (small == null ? "" : "<small>" + M3.esc(small) + "</small>") + "</span></div>";
    }

    private static String group(String key, boolean on, String title, String note, String fields) {
        return "<div class=\"of-group\" data-of-group=\"" + key + "\"" + (on ? "" : " hidden") + "><h3>" + title + "</h3><div class=\"of-f\">" + fields + "</div>" + (note == null ? "" : note) + "</div>";
    }

    private static String settingsCard(Model m) {
        return OpsUi.card("tune", "Settings", M3.linkButton("tonal", "explore", "Open the setup guide", PAGE + "?step=where", "data-m3-soft"), settingsForm(m.settings(), m.s3Secret(), m.driveKey(), m.drive()));
    }

    /** Every setting on one page; the field names and the route are those of {@link OffsiteService#saveSettings}. */
    static String settingsForm(OffsiteSettings s, boolean s3Secret, boolean driveKey, DriveAccount.View account) {
        StringBuilder f = new StringBuilder("<form action=\"" + PAGE + "/save\" method=\"post\" autocomplete=\"off\" class=\"ops-form of-set\" data-of-settings>");
        f.append("<div class=\"of-on\">").append(toggle("enabled", s.enabled(), "Offsite backups are on", "Works only with a complete target and a passphrase.")).append("</div>");
        f.append("<h3 class=\"of-h\">Where do the backups go?</h3>").append(OffsiteGuide.places(s.target(), false));
        String folder = OpsUi.field("Absolute folder path (outside the panel data folder)", input("folder_path", s.folderPath(), "maxlength=\"400\""));
        f.append(group("folder", "folder".equals(s.target()), "Folder", null, folder));
        String s3 = OpsUi.field("Endpoint, for example https://s3.eu-central-1.amazonaws.com", input("s3_endpoint", s.s3Endpoint(), "maxlength=\"200\" data-of-endpoint"))
                + OpsUi.field("Region", input("s3_region", s.s3Region(), "maxlength=\"40\"")) + OpsUi.field("Bucket", input("s3_bucket", s.s3Bucket(), "maxlength=\"63\""))
                + OpsUi.field("Access key" + (s.s3AccessKey().isEmpty() ? "" : " (now " + OffsiteSettings.mask(s.s3AccessKey()) + ", leave empty to keep)"), input("s3_access_key", "", "maxlength=\"128\" placeholder=\"" + M3.esc(OffsiteSettings.mask(s.s3AccessKey())) + "\""))
                + OpsUi.field("Secret key" + (s3Secret ? " (stored, leave empty to keep)" : ""), "<input name=\"s3_secret\" type=\"password\" autocomplete=\"new-password\" maxlength=\"256\" placeholder=\"" + (s3Secret ? "\u2022\u2022\u2022\u2022\u2022\u2022\u2022\u2022" : "") + "\">")
                + OpsUi.field("Prefix (optional, like a folder)", input("s3_prefix", s.s3Prefix(), "maxlength=\"200\""));
        f.append(group("s3", "s3".equals(s.target()), "S3-compatible storage", toggle("s3_path_style", s.s3PathStyle(), "Path-style addressing (needed for MinIO and most self-hosted storage)", null), s3));
        String drive = OpsUi.field("Address or id of the folder", input("drive_folder_id", s.driveFolderId(), "maxlength=\"300\" data-of-folder"))
                + OpsUi.field("Service account key file (JSON)" + (driveKey ? " (stored, leave empty to keep)" : ""), "<textarea name=\"drive_key\" rows=\"3\" autocomplete=\"off\" spellcheck=\"false\" placeholder=\"" + (driveKey ? "\u2022\u2022\u2022\u2022 stored \u2022\u2022\u2022\u2022" : "{ &quot;type&quot;: &quot;service_account&quot;, ... }") + "\"></textarea>");
        boolean service = OffsiteSettings.WAY_SERVICE.equals(s.driveWay());
        String choose = OpsUi.field("How Dash signs in", "<select name=\"drive_way\"><option value=\"google\"" + (service ? "" : " selected") + ">Sign in with Google</option><option value=\"service\"" + (service ? " selected" : "") + ">Service account (Google Workspace)</option></select>");
        boolean linked = account.connected() && !account.lost();
        String own = "<div data-of-way=\"google\"" + (service ? " hidden" : "") + ">" + OpsUi.li(linked ? "check_circle" : "link_off", linked ? "Google Drive is connected" : account.lost() ? "Google has ended the connection" : "Not connected yet",
                account.email().isEmpty() ? null : "<span data-i18n-skip>" + M3.esc(account.email()) + "</span>", M3.linkButton("tonal", linked ? "manage_accounts" : "link", linked ? "Manage" : "Connect", PAGE + "?step=details&target=drive&way=google", "data-m3-soft")) + "</div>";
        String tech = "<div data-of-way=\"service\" class=\"ops-stack\"" + (service ? "" : " hidden") + "><div class=\"of-f\">" + drive + "</div>" + OffsiteHowTo.driveWarning(false) + "<div class=\"ops-note\">The key is stored encrypted and never shown.</div></div>";
        f.append(group("drive", "drive".equals(s.target()), "Google Drive", own + tech, choose));
        String when = "<div class=\"of-f of-f2\"><div class=\"of-wide\">" + OpsUi.field("Upload", "<select name=\"mode\"><option value=\"after-backup\"" + ("interval".equals(s.mode()) ? "" : " selected") + ">After every successful backup</option><option value=\"interval\"" + ("interval".equals(s.mode()) ? " selected" : "") + ">On a schedule (newest backup every N hours)</option></select>") + "</div>"
                + OpsUi.field("Hours between uploads", input("interval_hours", String.valueOf(s.intervalHours()), "type=\"number\" min=\"1\" max=\"168\""))
                + OpsUi.field("Bandwidth cap in KB/s (0 = unlimited)", input("bandwidth_kbps", String.valueOf(s.bandwidthKbps()), "type=\"number\" min=\"0\" max=\"1000000\""))
                + OpsUi.field("Newest copies to keep (0 = all)", input("keep_last", String.valueOf(s.keepLast()), "type=\"number\" min=\"0\" max=\"365\""))
                + OpsUi.field("Also keep the last N days (0 = off)", input("keep_days", String.valueOf(s.keepDays()), "type=\"number\" min=\"0\" max=\"3650\"")) + "</div>";
        String test = toggle("test_enabled", s.testEnabled(), "Test the newest offsite backup automatically", null) + "<div class=\"of-f\">"
                + OpsUi.field("Every N days", input("test_interval_days", String.valueOf(s.testIntervalDays()), "type=\"number\" min=\"1\" max=\"90\""))
                + OpsUi.field("Temporary disk limit in MB", input("test_disk_limit_mb", String.valueOf(s.testDiskLimitMb()), "type=\"number\" min=\"64\" max=\"1048576\""))
                + "</div><div class=\"ops-note\">The test needs about twice the size of the backup for a short time.</div>"
                + toggle("notify_on_failure", s.notifyOnFailure(), "Alert the staff when something fails", "In the game and through the Discord audit webhook, for uploads and restore tests.");
        f.append("<div class=\"of-two\"><div class=\"of-group\"><h3>Schedule and retention</h3>").append(when).append("</div><div class=\"of-group\"><h3>Restore test</h3>").append(test).append("</div></div>");
        return f.append("<div>").append(M3.button("filled", "save", "Save settings", null)).append("</div></form>").toString();
    }

    static List<String> texts() {
        return List.of("Offsite copies are off", "Offsite copies are not ready", "The last upload failed", "The restore test failed", "Waiting for the first upload", "Offsite copies are healthy",
                "Encrypted copies outside this machine protect you when the machine itself is lost. Set a passphrase and a place, then switch it on.",
                "The target is not set up completely.", "Your offsite copy may be unusable. Run the test again after checking the target.", "Offsite backups", "Encrypted", "No passphrase",
                "Last upload", "Copies offsite", "Restore test", "Keeps", "none", "never", "skipped", "How a backup is protected", "Backup", "Made by the backup schedule", "Encrypt",
                "With your passphrase", "No passphrase yet", "Copy offsite", "Not yet", "Failed", "Never run", "Skipped", "Passed",
                "Backups are encrypted on this server with your passphrase before they leave it. A restore test downloads the newest copy and proves it can be opened.",
                "Object:", "Next automatic test:", "Run now", "Copies the newest backup to the target.", "Check target", "Writes, reads back and deletes a tiny test object.",
                "Open the setup guide", "What was checked", "Also keep the last N days (0 = off)", "Works only with a complete target and a passphrase.", "The key is stored encrypted and never shown.", "How Dash signs in", "Service account (Google Workspace)", "Not connected yet", "Google Drive is connected", "Google has ended the connection", "Manage", "Connect", "Connect again", "Connect Google Drive again. The backups wait and are sent afterwards.", "Temporary disk limit in MB",
                "The test needs about twice the size of the backup for a short time.", "Alert the staff when something fails", "In the game and through the Discord audit webhook, for uploads and restore tests.",
                "Change the passphrase", "Settings", "Schedule and retention", "Folder", "S3-compatible storage", "Google Drive",
                "Upload newest backup now", "Test now", "Downloads the newest offsite backup, decrypts it, unpacks it into a temporary folder and checks it; the live server is not touched.",
                "The passphrase protects every offsite backup. It is stored encrypted in this panel and is never shown again. Without it the offsite backups cannot be opened, by this panel or by anybody else. Keep a copy in a password manager or on paper, outside this server.",
                "I stored my passphrase elsewhere (password manager or paper), not only on this server.");
    }
}
