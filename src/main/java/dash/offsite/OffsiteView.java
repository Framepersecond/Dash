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
 * run-now actions, the upload queue, the passphrase and the settings in tabs. Routes and field names are unchanged.
 */
final class OffsiteView {
    private static final String PAGE = OffsiteModule.PAGE;
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC);

    private OffsiteView() {
    }

    record Model(Map<String, Object> st, OffsiteSettings settings, boolean admin, boolean s3Secret, boolean driveKey, long now) {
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
        StringBuilder main = new StringBuilder();
        main.append(pipelineCard(m));
        main.append(testCard(m));
        main.append(queueCard(st));
        StringBuilder side = new StringBuilder();
        if (m.admin()) {
            side.append(runCard());
            side.append(passphraseCard(st));
            side.append(settingsCard(m));
        } else {
            side.append(OpsUi.callout(null, "lock", "Only the main admin can change the offsite settings, the passphrase and the credentials."));
        }
        side.append(recoveryCard());
        String activity = str(st.get("activity"));
        return (activity.isEmpty() ? "" : OpsUi.callout("primary", "sync", M3.esc(activity) + "... reload this page to see the result.")) + hero(m)
                + "<div class=\"ops-cols\"><div class=\"ops-main\">" + main + "</div><div class=\"ops-side\">" + side + "</div></div>";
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
                + OpsUi.fact("Restore test", t == null ? "never" : Boolean.TRUE.equals(t.get("skipped")) ? "skipped" : Boolean.TRUE.equals(t.get("pass")) ? "passed " + OpsUi.ago(num(t.get("time")), m.now()) : "failed")
                + OpsUi.fact("Keeps", num(st.get("keepLast")) == 0 && num(st.get("keepDays")) == 0 ? "everything" : "last " + st.get("keepLast") + (num(st.get("keepDays")) > 0 ? " + " + st.get("keepDays") + " days" : ""));
        String chips = OpsUi.hchip(on ? "toggle_on" : "toggle_off", on ? "On" : "Off") + OpsUi.hchip("lock", Boolean.TRUE.equals(st.get("passphraseSet")) ? "Encrypted" : "No passphrase");
        String art = OpsUi.artNodes(new String[][] {{"inventory_2", on ? "done" : "off"}, {"lock", !on ? "off" : Boolean.TRUE.equals(st.get("passphraseSet")) ? "done" : "warn"},
                {"cloud_upload", !on ? "off" : up == null ? "off" : upFail ? "fail" : "done"}, {"fact_check", !on ? "off" : t == null ? "off" : testFail ? "fail" : Boolean.TRUE.equals(t.get("pass")) ? "done" : "off"}});
        return OpsUi.hero(tone, 12, chips, icon, "Offsite backups", title, sub, facts, null, art);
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
                b.append(OpsUi.steps(steps, false));
            }
        }
        if (enabled && st.get("nextTestAt") instanceof Number n) {
            b.append("<div class=\"ops-note\">Next automatic test: ").append(time(n)).append(" (in ").append(OpsUi.in(n.longValue(), m.now())).append(")</div>");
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
        return "<form action=\"" + PAGE + path + "\" method=\"post\" class=\"of-tile\"><div class=\"of-tile-t\">" + M3.button(kind, icon, label, null) + "</div><div class=\"ops-note\">" + text + "</div></form>";
    }

    private static String runCard() {
        return OpsUi.card("play_circle", "Run now", null,
                tile("/upload", "filled", "cloud_upload", "Upload newest backup now", "Copies the newest backup to the target.")
                        + tile("/test", "tonal", "fact_check", "Test now", "Downloads the newest offsite backup, decrypts it, unpacks it into a temporary folder and checks it; the live server is not touched.")
                        + tile("/check", "outline", "network_check", "Check target", "Writes, reads back and deletes a tiny test object."));
    }

    private static String passphraseCard(Map<String, Object> st) {
        boolean set = Boolean.TRUE.equals(st.get("passphraseSet"));
        StringBuilder b = new StringBuilder();
        b.append("<div class=\"ops-sub\">The passphrase protects every offsite backup. It is stored encrypted in this panel and is never shown again. <b>Without it the offsite backups cannot be opened</b>, by this panel or by anybody else. Keep a copy in a password manager or on paper, outside this server.</div>");
        if (set) {
            b.append(OpsUi.li("fingerprint", "Key fingerprint", "<code style=\"user-select:all\">" + M3.esc(str(st.get("fingerprint"))) + "</code> &middot; compare it with the note you made", M3.chip("Set", "ok")));
        } else {
            b.append(OpsUi.li("key_off", "No passphrase yet", "Set one before switching offsite backups on.", M3.chip("Missing", "warn")));
        }
        StringBuilder f = new StringBuilder("<form action=\"" + PAGE + "/passphrase\" method=\"post\" autocomplete=\"off\" class=\"ops-form\">");
        f.append(OpsUi.field(set ? "New passphrase" : "Passphrase (12 characters or more)", "<input name=\"passphrase\" type=\"password\" autocomplete=\"new-password\" minlength=\"12\" maxlength=\"256\" required>"))
                .append(OpsUi.field("Repeat the passphrase", "<input name=\"passphrase2\" type=\"password\" autocomplete=\"new-password\" minlength=\"12\" maxlength=\"256\" required>"))
                .append(OpsUi.check("stored", false, false, "I stored my passphrase elsewhere (password manager or paper), not only on this server.", null).replace("name=\"stored\" value=\"1\"", "name=\"stored\" value=\"1\" required"));
        if (set) {
            f.append(OpsUi.check("replace", false, false, "Replace the current passphrase. Older offsite backups stay encrypted with the old one and need it to be opened.", null));
        }
        f.append("<div>").append(M3.button("filled", "key", set ? "Replace passphrase" : "Save passphrase", null)).append("</div></form>");
        b.append(set ? OpsUi.details("key", "Change the passphrase", null, false, f.toString()) : f.toString());
        return OpsUi.card("key", "Passphrase", set ? M3.chip("Set", "ok") : M3.chip("Missing", "warn"), "<div class=\"ops-stack\">" + b + "</div>");
    }

    private static String recoveryCard() {
        String body = "<div class=\"ops-sub\">Offsite files end in <code>.zip.dbe</code>. You can open them without this panel: download the single-file decryptor, install any Java 11 or newer, and run:</div>"
                + "<pre class=\"of-code\"><code>java Decrypt.java backup_2026-01-01_12-00-00-000.zip.dbe \"your passphrase\"</code></pre>"
                + "<div class=\"ops-note\">The result is the normal backup .zip. Use <code>-</code> instead of the passphrase to be asked on the console, or set <code>DASH_OFFSITE_PASSPHRASE</code>.</div>"
                + "<div>" + M3.linkButton("tonal", "download", "Download Decrypt.java", PAGE + "/decrypt-tool", "download") + "</div>";
        return "<div class=\"ops-card of-recover\">" + OpsUi.details("lock_open", "Recover without this panel", null, false, body) + "</div>";
    }

    // ------------------------------------------------------------------ settings

    private static String input(String name, String value, String attrs) {
        return "<input name=\"" + name + "\" value=\"" + M3.esc(value) + "\" autocomplete=\"off\" spellcheck=\"false\" " + (attrs == null ? "" : attrs) + ">";
    }

    private static String select(String name, String current, String[][] options) {
        StringBuilder b = new StringBuilder("<select name=\"" + name + "\">");
        for (String[] o : options) {
            b.append("<option value=\"").append(M3.esc(o[0])).append("\"").append(o[0].equals(current) ? " selected" : "").append(">").append(M3.esc(o[1])).append("</option>");
        }
        return b.append("</select>").toString();
    }

    private static String settingsCard(Model m) {
        OffsiteSettings s = m.settings();
        boolean s3Secret = m.s3Secret();
        boolean driveKey = m.driveKey();
        StringBuilder f = new StringBuilder("<form action=\"" + PAGE + "/save\" method=\"post\" autocomplete=\"off\" class=\"ops-form\" data-of-settings>");
        f.append(OpsUi.tabs("of-set", new String[][] {{"target", "cloud", "Target"}, {"when", "schedule", "Schedule and retention"}, {"test", "fact_check", "Restore test"}}, "target", true));
        StringBuilder target = new StringBuilder();
        target.append(OpsUi.check("enabled", s.enabled(), false, "Offsite backups are on", null));
        target.append(OpsUi.field("Where do the backups go?", select("target", s.target(), new String[][] {{"", "Choose..."}, {"folder", "Local or NAS folder"},
                {"s3", "S3-compatible storage (AWS S3, Backblaze B2, Wasabi, MinIO)"}, {"drive", "Google Drive (service account)"}})));
        target.append("<div class=\"of-group\" data-of-group=\"folder\"><div class=\"ops-sub\"><b>Folder</b></div>")
                .append(OpsUi.field("Absolute folder path (outside the panel data folder)", input("folder_path", s.folderPath(), "maxlength=\"400\""))).append("</div>");
        target.append("<div class=\"of-group\" data-of-group=\"s3\"><div class=\"ops-sub\"><b>S3-compatible storage</b></div>")
                .append(OpsUi.field("Endpoint, for example https://s3.eu-central-1.amazonaws.com", input("s3_endpoint", s.s3Endpoint(), "maxlength=\"200\"")))
                .append(OpsUi.field("Region", input("s3_region", s.s3Region(), "maxlength=\"40\"")))
                .append(OpsUi.field("Bucket", input("s3_bucket", s.s3Bucket(), "maxlength=\"63\"")))
                .append(OpsUi.field("Prefix (optional, like a folder)", input("s3_prefix", s.s3Prefix(), "maxlength=\"200\"")))
                .append(OpsUi.field("Access key" + (s.s3AccessKey().isEmpty() ? "" : " (now " + OffsiteSettings.mask(s.s3AccessKey()) + ", leave empty to keep)"),
                        input("s3_access_key", "", "maxlength=\"128\" placeholder=\"" + M3.esc(OffsiteSettings.mask(s.s3AccessKey())) + "\"")))
                .append(OpsUi.field("Secret key" + (s3Secret ? " (stored, leave empty to keep)" : ""),
                        "<input name=\"s3_secret\" type=\"password\" autocomplete=\"new-password\" maxlength=\"256\" placeholder=\"" + (s3Secret ? "\u2022\u2022\u2022\u2022\u2022\u2022\u2022\u2022" : "") + "\">"))
                .append(OpsUi.check("s3_path_style", s.s3PathStyle(), false, "Path-style addressing (needed for MinIO and most self-hosted storage)", null)).append("</div>");
        target.append("<div class=\"of-group\" data-of-group=\"drive\"><div class=\"ops-sub\"><b>Google Drive</b></div>")
                .append(OpsUi.field("Folder id (the last part of the folder URL)", input("drive_folder_id", s.driveFolderId(), "maxlength=\"100\"")))
                .append(OpsUi.field("Service account key file (JSON)" + (driveKey ? " (stored, leave empty to keep)" : ""),
                        "<textarea name=\"drive_key\" rows=\"4\" autocomplete=\"off\" spellcheck=\"false\" placeholder=\"" + (driveKey ? "\u2022\u2022\u2022\u2022 stored \u2022\u2022\u2022\u2022" : "{ &quot;type&quot;: &quot;service_account&quot;, ... }") + "\"></textarea>"))
                .append("<div class=\"ops-note\">A service account has no storage space of its own: use a folder on a shared drive, or one shared with the account. The key is stored encrypted and never shown.</div></div>");
        f.append(OpsUi.panel("of-set", "target", true, "<div class=\"ops-form\">" + target + "</div>"));
        String when = OpsUi.field("Upload", select("mode", s.mode(), new String[][] {{"after-backup", "After every successful backup"}, {"interval", "On a schedule (newest backup every N hours)"}}))
                + OpsUi.field("Hours between uploads (schedule mode)", input("interval_hours", String.valueOf(s.intervalHours()), "type=\"number\" min=\"1\" max=\"168\""))
                + OpsUi.field("Keep the newest N copies (0 = no limit)", input("keep_last", String.valueOf(s.keepLast()), "type=\"number\" min=\"0\" max=\"365\""))
                + OpsUi.field("Also keep copies younger than N days (0 = off)", input("keep_days", String.valueOf(s.keepDays()), "type=\"number\" min=\"0\" max=\"3650\""))
                + OpsUi.field("Bandwidth cap in KB/s (0 = unlimited)", input("bandwidth_kbps", String.valueOf(s.bandwidthKbps()), "type=\"number\" min=\"0\" max=\"1000000\""))
                + OpsUi.check("notify_on_failure", s.notifyOnFailure(), false, "Alert the staff (Discord audit webhook and in-game) when an upload or a restore test fails", null);
        f.append(OpsUi.panel("of-set", "when", false, "<div class=\"ops-form\">" + when + "</div>"));
        String test = OpsUi.check("test_enabled", s.testEnabled(), false, "Test the newest offsite backup automatically", null)
                + OpsUi.field("Every N days", input("test_interval_days", String.valueOf(s.testIntervalDays()), "type=\"number\" min=\"1\" max=\"90\""))
                + OpsUi.field("Temporary disk limit in MB (the test needs about twice the size of the backup)", input("test_disk_limit_mb", String.valueOf(s.testDiskLimitMb()), "type=\"number\" min=\"64\" max=\"1048576\""));
        f.append(OpsUi.panel("of-set", "test", false, "<div class=\"ops-form\">" + test + "</div>"));
        f.append("<div>").append(M3.button("filled", "save", "Save settings", null)).append("</div></form>");
        return OpsUi.card("tune", "Settings", null, f.toString());
    }

    static List<String> texts() {
        return List.of("Offsite copies are off", "Offsite copies are not ready", "The last upload failed", "The restore test failed", "Waiting for the first upload", "Offsite copies are healthy",
                "Encrypted copies outside this machine protect you when the machine itself is lost. Set a passphrase and a place, then switch it on.",
                "The target is not set up completely.", "Your offsite copy may be unusable. Run the test again after checking the target.", "Offsite backups", "Encrypted", "No passphrase",
                "Last upload", "Copies offsite", "Restore test", "Keeps", "none", "never", "skipped", "How a backup is protected", "Backup", "Made by the backup schedule", "Encrypt",
                "With your passphrase", "No passphrase yet", "Copy offsite", "Not yet", "Failed", "Never run", "Skipped", "Passed",
                "Backups are encrypted on this server with your passphrase before they leave it. A restore test downloads the newest copy and proves it can be opened.",
                "Object:", "Next automatic test:", "Run now", "Copies the newest backup to the target.", "Check target", "Writes, reads back and deletes a tiny test object.",
                "Change the passphrase", "Settings", "Target", "Schedule and retention", "Folder", "S3-compatible storage", "Google Drive",
                "Upload newest backup now", "Test now", "Downloads the newest offsite backup, decrypts it, unpacks it into a temporary folder and checks it; the live server is not touched.",
                "The passphrase protects every offsite backup. It is stored encrypted in this panel and is never shown again. Without it the offsite backups cannot be opened, by this panel or by anybody else. Keep a copy in a password manager or on paper, outside this server.",
                "I stored my passphrase elsewhere (password manager or paper), not only on this server.");
    }
}
