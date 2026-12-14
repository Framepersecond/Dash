package dash.gdpr;

import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.web.M3;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** The pages of the data-protection tool. Everything dynamic goes through {@link M3#esc}. Platform free. */
final class GdprUi {
    private static final String P = GdprModule.PAGE;

    private GdprUi() {
    }

    static final List<String> TEXTS = new ArrayList<>(List.of(
            "GDPR tool", "Data protection", "Look up a player", "Player name or UUID", "Look up", "What is held about this player", "Create export", "Export as ZIP",
            "Mask IP addresses in the export", "Reason (goes into the request log)", "Preview erasure", "Also remove ban list and whitelist entries",
            "Erase now", "Erase this player's data?", "Type the confirmation text", "Legal hold", "Set legal hold", "Clear legal hold", "Request log", "Receipts",
            "Retention", "How long each store keeps data", "Stores", "Download", "Download receipt", "Download export", "Rows", "Store", "Table",
            "delete", "anonymise", "keep", "Nothing was changed. This is only a preview.", "The export expires after a short time.", "Save",
            "Stores are registered by the modules that own the data. A new module adds its own store with one line.",
            "Not covered: Minecraft's own files (world/playerdata, stats, advancements, usercache.json), other plugins' data, and copies already sent to outside services such as Discord.",
            "The audit log is a tamper-evident chain. Erasure never changes it; the displayed log shows a pseudonym instead of the name.",
            "Only the main admin can use this page.", "Not signed", "Signed with the audit key", "No requests yet.", "No receipts yet.",
            "Counts only: no content is shown here.", "A legal hold is set for this player", "No data is held about this player.", "Erase", "Back"));

    private static String time(long millis) {
        return GdprModule.stamp(millis);
    }

    private static FeatureResponse wrap(String body) {
        return FeatureResponse.page("GDPR tool", "<div style=\"display:flex;flex-direction:column;gap:16px;max-width:1000px\">" + body + "</div>");
    }

    private static String hiddenPlayer(Subject subject) {
        return M3.hidden("player", subject.display());
    }

    private static String back() {
        return "<div><a href=\"" + P + "\" style=\"color:var(--p)\">Back</a></div>";
    }

    // ------------------------------------------------------------------ overview

    static FeatureResponse overview(GdprModule m, FeatureRequest r, String banner) {
        GdprService s = m.service();
        StringBuilder b = new StringBuilder();
        if (banner != null) {
            b.append(banner);
        }
        b.append(M3.section("person_search", "Look up a player", null,
                "<form action=\"" + P + "/lookup\" method=\"post\" style=\"display:flex;gap:8px;flex-wrap:wrap;align-items:flex-end;margin:0\"><div style=\"flex:1 1 260px\">"
                        + M3.field("Player name or UUID", "<input name=\"player\" maxlength=\"40\" autocomplete=\"off\">", "var(--scl)") + "</div>"
                        + M3.button("filled", "search", "Look up", null) + "</form>"
                        + "<div style=\"font-size:13px;color:var(--onv)\">Counts only: no content is shown here.</div>"));
        StringBuilder stores = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:6px\">");
        for (GdprProvider p : s.registry().providers()) {
            stores.append(M3.row("database", M3.esc(p.title()), M3.esc(p.description()), M3.chip(p.id(), "neutral"), null));
        }
        stores.append("<div style=\"font-size:13px;color:var(--onv)\">Stores are registered by the modules that own the data. A new module adds its own store with one line.</div>");
        stores.append("<div style=\"font-size:13px;color:var(--onv)\">Not covered: Minecraft's own files (world/playerdata, stats, advancements, usercache.json), other plugins' data, and copies already sent to outside services such as Discord.</div>");
        stores.append("<div style=\"font-size:13px;color:var(--onv)\">The audit log is a tamper-evident chain. Erasure never changes it; the displayed log shows a pseudonym instead of the name.</div></div>");
        b.append(M3.section("database", "Stores", M3.chip(String.valueOf(s.registry().providers().size()), "neutral"), stores.toString()));
        b.append(M3.section("schedule", "Retention", null, retention(m, s)));
        List<LegalHolds.Hold> holds = s.holds().all();
        if (!holds.isEmpty()) {
            StringBuilder h = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:6px\">");
            for (LegalHolds.Hold hold : holds) {
                h.append(M3.row("gavel", "Legal hold since " + M3.esc(time(hold.since())), M3.esc(hold.reason() + " (set by " + hold.by() + ")"), M3.chip("hold", "warn"), null));
            }
            b.append(M3.section("gavel", "Legal hold", M3.chip(String.valueOf(holds.size()), "warn"), h.append("</div>").toString()));
        }
        StringBuilder log = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:6px\">");
        List<RequestLog.Entry> entries = s.log().recent(30);
        if (entries.isEmpty()) {
            log.append(M3.empty("history", "No requests yet.", null));
        }
        for (RequestLog.Entry e : entries) {
            log.append(M3.row("history", M3.esc(e.kind()) + " &middot; " + M3.esc(e.subject()), M3.esc(time(e.time()) + " - " + e.actor() + (e.reason().isEmpty() ? "" : " - " + e.reason()) + (e.result().isEmpty() ? "" : " - " + e.result())), null, null));
        }
        b.append(M3.section("history", "Request log", null, log.append("</div>").toString()));
        List<String> receipts = s.receiptIds();
        StringBuilder rc = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:6px\">");
        if (receipts.isEmpty()) {
            rc.append(M3.empty("receipt_long", "No receipts yet.", null));
        }
        for (int i = receipts.size() - 1; i >= 0 && i >= receipts.size() - 20; i--) {
            rc.append(M3.row("receipt_long", M3.esc(receipts.get(i)), null, M3.linkButton("tonal", "download", "Download receipt", P + "/receipt?id=" + receipts.get(i), null), null));
        }
        b.append(M3.section("receipt_long", "Receipts", null, rc.append("</div>").toString()));
        return wrap(b.toString());
    }

    private static String retention(GdprModule m, GdprService s) {
        StringBuilder b = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:6px\">");
        for (GdprProvider p : s.registry().providers()) {
            for (GdprProvider.RetentionInfo info : p.retention()) {
                String control = "";
                String text = info.text();
                if (!info.configKey().isEmpty()) {
                    long now = m.retentionValue(info);
                    control = "<form action=\"" + P + "/retention\" method=\"post\" style=\"display:flex;gap:6px;align-items:center;margin:0\">" + M3.hidden("key", info.configKey())
                            + "<input name=\"value\" inputmode=\"numeric\" value=\"" + (now < 0 ? "" : String.valueOf(now)) + "\" aria-label=\"" + M3.esc(info.what()) + "\" style=\"width:90px;height:40px;border-radius:12px;border:1px solid var(--ol);background:transparent;color:var(--on);padding:0 10px\"> "
                            + M3.esc(info.unit()) + M3.button("tonal", "save", "Save", null) + "</form>";
                }
                b.append(M3.row("schedule", M3.esc(info.what()) + " &middot; " + M3.esc(p.title()), M3.esc(text), control, null));
            }
        }
        return b.append("</div>").toString();
    }

    // ------------------------------------------------------------------ one player

    static FeatureResponse subjectPage(GdprModule m, FeatureRequest r, Subject subject, GdprService.Summary summary, String banner) {
        StringBuilder b = new StringBuilder(back());
        if (banner != null) {
            b.append(banner);
        }
        StringBuilder head = new StringBuilder();
        head.append(M3.row("person", M3.esc(subject.hasName() ? subject.name() : "Unknown name"), M3.esc(subject.hasUuid() ? subject.uuid() : "UUID not known") + " &middot; pseudonym " + M3.esc(summary.token()),
                M3.chip(summary.total() + " rows", summary.total() == 0 ? "neutral" : "info"), null));
        if (summary.hold() != null) {
            head.append(M3.banner("gavel", "A legal hold is set for this player: " + M3.esc(summary.hold().reason()) + " (since " + M3.esc(time(summary.hold().since())) + "). It cannot be erased until the hold is cleared.", "warn"));
        }
        StringBuilder stores = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:6px\">");
        for (GdprService.StoreCount c : summary.stores()) {
            StringBuilder tables = new StringBuilder();
            for (Map.Entry<String, Long> e : c.tables().entrySet()) {
                tables.append(tables.length() == 0 ? "" : ", ").append(e.getKey()).append(' ').append(e.getValue());
            }
            stores.append(M3.row("database", M3.esc(c.title()), M3.esc(tables.toString()) + (c.error().isEmpty() ? "" : " - " + M3.esc(c.error())), M3.chip(String.valueOf(c.rows()), c.rows() == 0 ? "neutral" : "info"), null));
        }
        if (summary.total() == 0) {
            stores.append(M3.empty("inbox", "No data is held about this player.", null));
        }
        head.append(stores.append("</div>"));
        b.append(M3.section("person", "What is held about this player", null, "<div style=\"display:flex;flex-direction:column;gap:8px\">" + head + "</div>"));
        b.append(M3.section("download", "Export as ZIP", null, "<form action=\"" + P + "/export\" method=\"post\" style=\"display:flex;flex-direction:column;gap:10px;margin:0\">" + hiddenPlayer(subject)
                + "<label style=\"display:flex;gap:8px;align-items:center\"><input type=\"checkbox\" name=\"mask\" value=\"1\"> Mask IP addresses in the export</label>"
                + M3.field("Reason (goes into the request log)", "<input name=\"reason\" maxlength=\"300\" autocomplete=\"off\">", "var(--scl)")
                + "<div>" + M3.button("filled", "folder_zip", "Create export", null) + "</div></form>"));
        b.append(M3.section("delete_forever", "Erase", null, "<form action=\"" + P + "/erase-preview\" method=\"post\" style=\"display:flex;flex-direction:column;gap:10px;margin:0\">" + hiddenPlayer(subject)
                + "<label style=\"display:flex;gap:8px;align-items:center\"><input type=\"checkbox\" name=\"serverlists\" value=\"1\"> Also remove ban list and whitelist entries</label>"
                + M3.field("Reason (goes into the request log)", "<input name=\"reason\" maxlength=\"300\" autocomplete=\"off\">", "var(--scl)")
                + "<div>" + M3.button("outline", "preview", "Preview erasure", null) + "</div></form>"));
        boolean held = summary.hold() != null;
        b.append(M3.section("gavel", "Legal hold", null, "<form action=\"" + P + "/hold\" method=\"post\" style=\"display:flex;flex-direction:column;gap:10px;margin:0\">" + hiddenPlayer(subject)
                + M3.hidden("do", held ? "clear" : "set")
                + M3.field("Reason (goes into the request log)", "<input name=\"reason\" maxlength=\"300\" autocomplete=\"off\">", "var(--scl)")
                + "<div>" + M3.button("tonal", "gavel", held ? "Clear legal hold" : "Set legal hold", null) + "</div></form>"));
        return wrap(b.toString());
    }

    static FeatureResponse exportPage(GdprModule m, FeatureRequest r, Subject subject, GdprService.ExportResult result) {
        StringBuilder b = new StringBuilder(back());
        b.append(M3.banner("check_circle", "The export has " + result.rows() + " entries in " + result.perStore().size() + " stores. It expires at " + M3.esc(time(result.expires())) + ".", "ok"));
        StringBuilder rows = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:6px\">");
        for (Map.Entry<String, Long> e : result.perStore().entrySet()) {
            rows.append(M3.row("database", M3.esc(e.getKey()), null, M3.chip(String.valueOf(e.getValue()), e.getValue() == 0 ? "neutral" : "info"), null));
        }
        rows.append("<div>").append(M3.linkButton("filled", "download", "Download export", P + "/download?id=" + result.id(), null)).append("</div></div>");
        b.append(M3.section("folder_zip", "Export as ZIP", M3.chip(result.bytes() / 1024 + " KB", "neutral"), rows.toString()));
        return wrap(b.toString());
    }

    // ------------------------------------------------------------------ erasure

    static FeatureResponse previewPage(GdprModule m, FeatureRequest r, Subject subject, ErasePlan plan, GdprService.Options options) {
        return previewPage(m, r, subject, plan, options, null);
    }

    static FeatureResponse previewPage(GdprModule m, FeatureRequest r, Subject subject, ErasePlan plan, GdprService.Options options, String refusal) {
        StringBuilder b = new StringBuilder(back());
        if (refusal != null) {
            b.append(M3.banner("error", M3.esc(refusal), "err"));
        }
        b.append(M3.banner("info", "Nothing was changed. This is only a preview.", "info"));
        b.append(M3.section("preview", "Preview erasure", M3.chip(plan.sentence().replace("This will ", ""), "neutral"), "<div style=\"display:flex;flex-direction:column;gap:10px\"><div style=\"font-weight:600\">"
                + M3.esc(plan.sentence()) + "</div>" + planRows(plan) + "</div>"));
        LegalHolds.Hold hold = m.service().holds().get(subject);
        if (hold != null) {
            b.append(M3.banner("gavel", "A legal hold is set: " + M3.esc(hold.reason()) + ". Clear it before erasing.", "warn"));
        }
        String phrase = GdprService.confirmPhrase(subject);
        String reason = r.form("reason") == null ? "" : r.form("reason");
        b.append(M3.section("delete_forever", "Erase", null, "<form action=\"" + P + "/erase\" method=\"post\" style=\"display:flex;flex-direction:column;gap:10px;margin:0\">" + hiddenPlayer(subject)
                + M3.hidden("digest", plan.digest()) + (options.removeServerLists() ? M3.hidden("serverlists", "1") : "")
                + "<div style=\"font-size:14px\">Type <strong style=\"font-family:monospace\">" + M3.esc(phrase) + "</strong> to confirm.</div>"
                + M3.field("Type the confirmation text", "<input name=\"typed\" maxlength=\"80\" autocomplete=\"off\">", "var(--scl)")
                + M3.field("Reason (goes into the request log)", "<input name=\"reason\" maxlength=\"300\" autocomplete=\"off\" value=\"" + M3.esc(reason) + "\">", "var(--scl)")
                + "<div>" + M3.button("danger", "delete_forever", "Erase now", M3.confirm("delete_forever", "Erase this player's data?", "This cannot be undone. A signed receipt is created.", "Erase", true)) + "</div></form>"));
        return wrap(b.toString());
    }

    private static String planRows(ErasePlan plan) {
        StringBuilder rows = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:6px\">");
        for (ErasePlan.ProviderPlan p : plan.providers()) {
            for (GdprProvider.Step step : p.steps()) {
                if (step.rows() == 0 && step.mode() != GdprProvider.Mode.KEEP) {
                    continue;
                }
                if (step.rows() == 0) {
                    continue;
                }
                String tone = step.mode() == GdprProvider.Mode.DELETE ? "err" : step.mode() == GdprProvider.Mode.ANONYMISE ? "warn" : "ok";
                rows.append(M3.row(step.mode() == GdprProvider.Mode.KEEP ? "lock" : step.mode() == GdprProvider.Mode.DELETE ? "delete" : "visibility_off",
                        M3.esc(p.title()) + " &middot; " + M3.esc(step.table()), step.note().isEmpty() ? null : M3.esc(step.note()),
                        M3.chip(step.mode().name().toLowerCase(Locale.ROOT) + " " + step.rows(), tone), null));
            }
            if (!p.error().isEmpty()) {
                rows.append(M3.banner("error", M3.esc(p.title() + ": " + p.error()), "err"));
            }
        }
        if (plan.deleted() + plan.anonymised() + plan.kept() == 0) {
            rows.append(M3.empty("inbox", "No data is held about this player.", null));
        }
        return rows.append("</div>").toString();
    }

    static FeatureResponse erasedPage(GdprModule m, FeatureRequest r, String token, GdprService.EraseResult result) {
        StringBuilder b = new StringBuilder(back());
        b.append(M3.banner(result.plan().hasErrors() ? "warning" : "check_circle", M3.esc(result.message()), result.plan().hasErrors() ? "warn" : "ok"));
        boolean signed = result.receiptJson().contains("\"signed\":true");
        b.append(M3.section("receipt_long", "Receipts", M3.chip(signed ? "Signed with the audit key" : "Not signed", signed ? "ok" : "warn"),
                "<div style=\"display:flex;flex-direction:column;gap:10px\"><div style=\"font-weight:600\">" + M3.esc(result.plan().sentence().replace("This will", "Done:").replace("delete ", "deleted ").replace("anonymise ", "anonymised ")) + "</div>" + planRows(result.plan())
                        + "<div style=\"font-size:13px;color:var(--onv)\">The preview " + (result.matchedPreview() ? "matched" : "did not match") + " what was done. Pseudonym: " + M3.esc(token) + ".</div>"
                        + "<div>" + M3.linkButton("filled", "download", "Download receipt", P + "/receipt?id=" + result.receiptId(), null) + "</div></div>"));
        return wrap(b.toString());
    }
}
